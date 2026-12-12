// SPDX-License-Identifier: MIT
#include "compat_cpu.hpp"
#include "menu_session.hpp"
#include <map>
#include <cstring>
#include <algorithm>
#include <unicorn/unicorn.h>
#include <unicorn/arm64.h>
#include <new>
#include <utility>

namespace hnr {
namespace {

constexpr uint64_t kWallBudgetMicros = 4000000;

class Cpu {
public:
    explicit Cpu(CpuExecution& execution) : exec_(execution) {}
    ~Cpu() { if (cpu_) uc_close(cpu_); }
    Fault run(const std::vector<CpuRegion>& regions);

private:
    uc_engine* cpu_ = nullptr;
    CpuExecution& exec_;
    Fault fault_ = Fault::none;
    size_t mapped_heap_ = 0;
    std::map<uint64_t, size_t> shared_;
    uint64_t library_call_ = 0;
    enum FbApi { Create, Linear, Close, Begin, End, FbCount };
    std::array<uint64_t,FbCount> fb_{};
    uint64_t buttons_ = 0;
    struct Context {
        uc_context* ptr = nullptr;
        Context() = default;
        Context(const Context&) = delete;
        ~Context() { if (ptr) uc_context_free(ptr); }
    };
    struct Worker {
        Context context;
        uint64_t condition = 0, mutex = 0, resume = 0;
        bool signaled = false;
    };
    std::map<uint64_t,Worker> workers_;
    struct Task {
        Context cpu;
        std::array<uint8_t,0x1000> tls{};
        uint64_t entry=0,arg=0,sp=0,condition=0,mutex=0;
        bool ready=false, done=false;
    };
    std::map<uint32_t,Task> tasks_;
    uint32_t active_task_=0;
    bool switching_=false;
    unsigned waits_=0, requested_=0;
    CpuRegion data_region_{};
    uint8_t* heap_data_=nullptr;
    uint64_t code_base_=0,code_length_=0;
    bool sent_process_=false;
    static constexpr uint32_t server=0x801,client=0x802,process=0x803;
    std::map<uint64_t,std::pair<uint64_t,uint64_t>> mirrors_;
    Fault switch_task(uint64_t& pc);
    Context caller_;
    uint64_t active_worker_ = 0, caller_pc_ = 0, join_result_ = 0;
    Fault schedule(uint64_t offset, uint64_t& pc, uint64_t x0, uint64_t x1);
    Fault worker_return(uint64_t& pc);
    Fault menu_call(uint64_t& pc);
    int present_menu();
    static void on_library(uc_engine* engine, uint64_t pc, uint32_t, void* data) {
        static_cast<Cpu*>(data)->library_call_ = pc;
        uc_emu_stop(engine);
    }
    std::array<std::pair<unsigned, uint64_t>, 8> recent_{};
    size_t calls_ = 0;
    bool failed(uc_err code);
    bool load_region(const CpuRegion& region);
    void interrupt();
    void stop(Fault fault) {
        fault_ = fault;
        uc_emu_stop(cpu_);
    }
    static void on_interrupt(uc_engine*, uint32_t, void* data) { static_cast<Cpu*>(data)->interrupt(); }
    static void on_block(uc_engine*, uint64_t, uint32_t, void* data) {
        auto& self = *static_cast<Cpu*>(data);
        if (self.exec_.stopped()) self.stop(Fault::stopped);
    }
};

bool Cpu::failed(uc_err code) {
    if (code == UC_ERR_OK) return false;
    exec_.diagnostic = uc_strerror(code);
    return true;
}

bool Cpu::load_region(const CpuRegion& region) {
    if (region.shared && region.address>=exec_.entry && region.address<exec_.tls &&
        region.permissions==(cpu_read|cpu_write)) data_region_=region;
    if (region.address==exec_.heap) heap_data_=region.shared;
    if (region.shared) {
        return !failed(uc_mem_map_ptr(cpu_, region.address, region.size, region.permissions, region.shared));
    }
    if (failed(uc_mem_map(cpu_, region.address, region.size, region.permissions))) return false;
    return !region.initial || !failed(uc_mem_write(cpu_, region.address, region.initial, region.size));
}

void Cpu::interrupt() {
    try {
        uint64_t pc = 0;
        uint32_t code = 0;
        if (failed(uc_reg_read(cpu_, UC_ARM64_REG_PC, &pc)) || pc < 4 ||
            failed(uc_mem_read(cpu_, pc - 4, &code, sizeof(code))) || (code & 0xffe0001f) != 0xd4000001) {
            stop(Fault::instruction);
            return;
        }
        auto& regs = exec_.registers;
        for (unsigned i = 0; i < regs.size(); ++i) {
            if (failed(uc_reg_read(cpu_, UC_ARM64_REG_X0 + i, &regs[i]))) {
                stop(Fault::instruction);
                return;
            }
        }
        const unsigned svc = (code >> 5) & 0xffff;
        Fault fault = Fault::none;
        bool boot=exec_.menu && exec_.menu->system_entry;
        bool app=exec_.menu && (!exec_.menu->loader || boot);
        // The loader sends its own handle to a single guest thread. This local
        // endpoint never represents a host process or a host memory mapping.
        if (boot && svc==0x4b) {
            regs[0]=0xd401; // No separate JIT code memory service.
        } else if (boot && svc==0x40 && !regs[2]) {
            regs[0]=0; regs[1]=server; regs[2]=client;
        } else if (boot && svc==0x21 && regs[0]==client) {
            uint32_t message[4]{};
            if (uc_mem_read(cpu_,exec_.tls,message,16) || message[1]!=0x80000000 ||
                message[2]!=2 || message[3]!=0xffff8001) return stop(Fault::guest_memory);
            sent_process_=true;
            switching_=true;
            regs[0]=0xf601; // peer closes after receiving its local process handle
        } else if (boot && svc==0x43 && active_task_ && sent_process_) {
            uint32_t h=0, message[]={0,0x80000000,2,process};
            if (regs[2]!=1 || uc_mem_read(cpu_,regs[1],&h,4) || h!=server ||
                uc_mem_write(cpu_,exec_.tls,message,sizeof(message))) return stop(Fault::guest_memory);
            regs[0]=regs[1]=0;
        } else if (boot && svc==0x16 && (regs[0]==client || regs[0]==server)) {
            regs[0]=0;
        } else if (boot && svc==0x77 && regs[0]==process) {
            const auto dst=regs[1],src=regs[2],length=regs[3];
            const auto& target=exec_.menu->programs.at("hbmenu.nro");
            if(code_base_ || dst<0x8000000 || dst>=0x8000000000 || src!=exec_.heap ||
               length>mapped_heap_ || length>0x8000000000-dst || length<0x80 ||
               target.size()<0x80) return stop(Fault::map);
            uint32_t image_size=0;
            if(uc_mem_read(cpu_,src+24,&image_size,4) || image_size<0x80 || image_size>length ||
               image_size>target.size() || !std::equal(target.begin(),target.begin()+image_size,heap_data_))
                return stop(Fault::image);
            if(failed(uc_mem_map_ptr(cpu_,dst,length,UC_PROT_READ,heap_data_))) return stop(Fault::map);
            code_base_=dst;code_length_=length;
            regs[0]=0;
        } else if (boot && svc==0x73 && regs[0]==process && code_base_) {
            const auto start=regs[1]-code_base_, len=regs[2], perms=regs[3];
            if (start>code_length_ || len>code_length_-start || (perms!=1 && perms!=3 && perms!=5) ||
                failed(uc_mem_protect(cpu_,regs[1],len,perms))) return stop(Fault::protect);
            if (!start && perms==5) {
                uc_hook hook{};
                if(failed(uc_hook_add(cpu_,&hook,UC_HOOK_CODE,reinterpret_cast<void*>(on_library),
                                      this,code_base_,code_base_))) return stop(Fault::map);
            }
            regs[0]=0;
        } else if (app && svc==0x65) {
            // No other applications are visible inside this private runtime.
            regs[0]=regs[1]=0;
        } else if (app && (svc==4 || svc==5)) {
            auto dst=regs[0],src=regs[1],len=regs[2];
            if (dst < exec_.stack || len>0x200000 || !len || ((dst|src|len)&4095) ||
                dst>exec_.heap-len) return stop(Fault::map);
            uint8_t* backing=nullptr;
            if (src-exec_.heap<=mapped_heap_ && len<=mapped_heap_-(src-exec_.heap))
                backing=heap_data_+(src-exec_.heap);
            else if (src-data_region_.address<=data_region_.size && len<=data_region_.size-(src-data_region_.address))
                backing=data_region_.shared+(src-data_region_.address);
            if (!backing) return stop(Fault::map);
            if(svc==4) {
                if (failed(uc_mem_map_ptr(cpu_,dst,len,UC_PROT_READ|UC_PROT_WRITE,backing))) return stop(Fault::map);
                mirrors_[dst]={src,len};
            } else {
                auto it=mirrors_.find(dst);
                if (it==mirrors_.end() || it->second!=std::make_pair(src,len) ||
                    failed(uc_mem_unmap(cpu_,dst,len))) return stop(Fault::map);
                mirrors_.erase(it);
            }
            regs[0]=0;
        } else if (app && svc==8) {
            if (tasks_.size()>5) return stop(Fault::map);
            auto id=0x600+tasks_.size();
            auto& t=tasks_[id];
            t.entry=regs[1]; t.arg=regs[2]; t.sp=regs[3];
            regs[0]=0; regs[1]=id;
        } else if (app && svc==15 && tasks_.count(regs[0])) {
            regs[0]=(regs[2]&1) ? 0 : 0xd201;
        } else if (app && svc==9 && tasks_.count(regs[0])) {
            tasks_[regs[0]].ready=true;
            requested_=regs[0];
            switching_=!boot; regs[0]=0;
        } else if (app && active_task_ && (svc==10 || svc==11)) {
            if (svc==10) tasks_[active_task_].done=true;
            switching_=true; regs[0]=0;
        } else if (app && svc==0x1c && active_task_) {
            auto& task=tasks_.at(active_task_);
            task.mutex=regs[0]; task.condition=regs[1];
            uint32_t zero=0;
            if (failed(uc_mem_write(cpu_,task.mutex,&zero,4))) return stop(Fault::guest_memory);
            regs[0]=0; switching_=true;
        } else if (app && svc==0x1a) {
            uint32_t value=0;
            if (failed(uc_mem_read(cpu_,regs[1],&value,4))) return stop(Fault::guest_memory);
            if (value==(regs[0]|0x40000000)) {
                if (++waits_>64) return stop(Fault::budget);
                pc-=4;
                if(failed(uc_reg_write(cpu_,UC_ARM64_REG_PC,&pc))) return stop(Fault::instruction);
                switching_=true;
            } else regs[0]=0;
        } else if (app && svc==0x1b) {
            uint32_t zero=0;
            if(failed(uc_mem_write(cpu_,regs[0],&zero,4))) return stop(Fault::guest_memory);
            regs[0]=0;
        } else if (app && svc==0x16 && regs[0] && tasks_.count(regs[0])) {
            regs[0]=tasks_[regs[0]].done ? 0 : 0xe401;
        } else if (app && svc==0x18 && regs[2]==1) {
            uint32_t h=0;
            if (failed(uc_mem_read(cpu_,regs[1],&h,4))) return stop(Fault::guest_memory);
            if (h && tasks_.count(h)) {
                if(!tasks_[h].done && regs[3]) {
                    requested_=h;
                    if (++waits_>64) return stop(Fault::budget);
                    pc-=4;
                    if(failed(uc_reg_write(cpu_,UC_ARM64_REG_PC,&pc))) return stop(Fault::instruction);
                    switching_=true;
                } else {regs[0]=tasks_[h].done ? 0 : 0xea01; regs[1]=0;}
            } else fault=exec_.service(svc);
        } else if (exec_.menu && svc == 0x1d) {
            for(auto& pair:tasks_) if(pair.second.condition==regs[0]) pair.second.condition=0;
            regs[0] = 0;
        } else if (exec_.menu && (svc == 0x13 || svc == 0x14)) {
            const auto address = regs[1], size = regs[2];
            auto* bytes = exec_.shared_region(regs[0], size);
            if (!bytes || address < 0x8000000 || address > 0x8000000000 - size || (address & 4095)) {
                return stop(Fault::map);
            }
            if (svc == 0x13) {
                if (regs[3] != 1 || failed(uc_mem_map_ptr(cpu_, address, size, UC_PROT_READ, bytes)))
                    return stop(Fault::map);
                shared_.emplace(address,size);
            } else {
                auto it = shared_.find(address);
                if (it == shared_.end() || it->second != size || failed(uc_mem_unmap(cpu_,address,size)))
                    return stop(Fault::map);
                shared_.erase(it);
            }
            regs[0] = 0;
        } else fault = exec_.service(svc);
        if (fault == Fault::none) recent_[calls_++ % recent_.size()] = {svc, regs[0]};
        if (fault != Fault::none || exec_.exited()) {
            if (fault != Fault::none) {
                if (!exec_.diagnostic.empty()) exec_.diagnostic += " / ";
                exec_.diagnostic += "AArch64 SVC " + std::to_string(svc) + " at " + std::to_string(pc - 4) +
                    " / X0-X2 " + std::to_string(regs[0]) + "," + std::to_string(regs[1]) + "," + std::to_string(regs[2]);
                exec_.diagnostic += " / recent SVC results";
                const size_t start = calls_ > recent_.size() ? calls_ - recent_.size() : 0;
                for (size_t i = start; i < calls_; ++i) {
                    const auto& item = recent_[i % recent_.size()];
                    exec_.diagnostic += " " + std::to_string(item.first) + "=" + std::to_string(item.second);
                }
            }
            stop(fault);
            return;
        }
        const auto protection = exec_.protect();
        if (protection && failed(uc_mem_protect(cpu_, protection->address, protection->size, protection->permissions))) {
            stop(Fault::map);
            return;
        }
        const size_t heap = exec_.heap_size();
        if (heap != mapped_heap_) {
            const size_t begin = heap < mapped_heap_ ? heap : mapped_heap_;
            const size_t end = heap < mapped_heap_ ? mapped_heap_ : heap;
            const unsigned flags = heap > mapped_heap_ ? UC_PROT_READ | UC_PROT_WRITE : UC_PROT_NONE;
            if (failed(uc_mem_protect(cpu_, exec_.heap + begin, end - begin, flags))) {
                stop(Fault::map);
                return;
            }
            mapped_heap_ = heap;
        }
        for (unsigned i = 0; i < regs.size(); ++i) {
            if (failed(uc_reg_write(cpu_, UC_ARM64_REG_X0 + i, &regs[i]))) {
                stop(Fault::instruction);
                return;
            }
        }
        if (switching_ || exec_.waiting_for_button) uc_emu_stop(cpu_);
    } catch (const std::bad_alloc&) {
        stop(Fault::map);
    }
}

// Read the active entry for accessibility and focus restoration. Actual dispatch
// uses only the loader NextLoadPath buffer after normal guest process exit.
int Cpu::present_menu() {
    uint8_t active = 0;
    const uint64_t menus = exec_.entry - 0x80 + 0x246f18;
    if (failed(uc_mem_read(cpu_, menus, &active, 1)) || active > 1) return -2;
    struct List {
        uint64_t first, last;
        int32_t count, focus, scroll;
    } list{};
    if (failed(uc_mem_read(cpu_, menus + 8 + active * 0x428, &list, sizeof(list)))) return -2;
    if (list.focus < 0 || list.focus >= list.count || list.count > 32) return -2;
    auto node = list.first;
    for (int i = 0; i < list.focus; ++i) {
        if (failed(uc_mem_read(cpu_, node + 8, &node, 8))) return -2;
    }
    char path[256]{};
    if (failed(uc_mem_read(cpu_, node + 20, path, sizeof(path)-1))) return -2;
    return exec_.menu->present(path, list.focus, list.scroll);
}

// Cooperative C11 support for hbmenu's two idle workers. Run the original
// entry routines until their condition wait, then resume them on signal/join.
// Neither worker needs timer or network polling in an offline session.
Fault Cpu::schedule(uint64_t offset, uint64_t& pc, uint64_t x0, uint64_t x1) {
    const uint64_t base = exec_.entry - 0x80;
    constexpr uint64_t success = 4; // newlib thrd_success
    if (offset == 0x191460) { // cnd_signal
        for (auto& item : workers_) {
            if (item.second.condition == x0) item.second.signaled = true;
        }
        return failed(uc_reg_write(cpu_, UC_ARM64_REG_X0, &success)) ? Fault::instruction : Fault::none;
    }
    if (offset == 0x191520 || offset == 0x1914c0) { // cnd_wait / cnd_timedwait
        auto it = workers_.find(active_worker_);
        if (it == workers_.end() || it->second.condition) return Fault::syscall;
        auto& worker = it->second;
        worker.condition = x0;
        worker.mutex = x1;
        worker.resume = pc;
        if (failed(uc_context_alloc(cpu_, &worker.context.ptr)) ||
            failed(uc_context_save(cpu_,worker.context.ptr)) ||
            failed(uc_reg_write(cpu_, UC_ARM64_REG_X0, &x1)) ||
            failed(uc_reg_write(cpu_, UC_ARM64_REG_LR, &exec_.return_address))) return Fault::instruction;
        pc = base + 0x191640; // guest mtx_unlock
        return Fault::none;
    }
    if (active_worker_) return Fault::syscall;
    if (!caller_.ptr && failed(uc_context_alloc(cpu_, &caller_.ptr))) return Fault::map;
    caller_pc_ = pc;
    if (failed(uc_context_save(cpu_,caller_.ptr))) return Fault::instruction;
    if (offset == 0x1916a0) { // thrd_create
        if (workers_.size() >= 2 || (x1 != base+0x9190 && x1 != base+0xb6f0)) return Fault::syscall;
        active_worker_ = workers_.size()+1;
        workers_.try_emplace(active_worker_);
        uint64_t arg = 0, sp = exec_.stack - active_worker_ * 0x10000;
        if (failed(uc_mem_write(cpu_, x0, &active_worker_, 8)) ||
            failed(uc_reg_read(cpu_, UC_ARM64_REG_X2, &arg)) ||
            failed(uc_reg_write(cpu_, UC_ARM64_REG_X0, &arg)) ||
            failed(uc_reg_write(cpu_, UC_ARM64_REG_SP, &sp)) ||
            failed(uc_reg_write(cpu_, UC_ARM64_REG_LR, &exec_.return_address))) return Fault::instruction;
        pc = x1;
    } else { // thrd_join
        auto it = workers_.find(x0);
        if (it == workers_.end() || !it->second.signaled) return Fault::syscall;
        auto& worker = it->second;
        active_worker_ = x0;
        join_result_ = x1;
        if (failed(uc_context_restore(cpu_,worker.context.ptr)) ||
            failed(uc_reg_write(cpu_, UC_ARM64_REG_X0, &worker.mutex)) ||
            failed(uc_reg_write(cpu_, UC_ARM64_REG_LR, &worker.resume))) return Fault::instruction;
        pc = base + 0x1915e0; // guest mtx_lock before resuming the waiter
    }
    return Fault::none;
}

Fault Cpu::worker_return(uint64_t& pc) {
    auto it = workers_.find(active_worker_);
    if (it == workers_.end() || !it->second.condition) return Fault::syscall;
    if (it->second.signaled) {
        uint32_t result = 0;
        if (failed(uc_reg_read(cpu_,UC_ARM64_REG_W0,&result)) ||
            (join_result_ && failed(uc_mem_write(cpu_,join_result_,&result,4)))) return Fault::guest_memory;
        workers_.erase(it);
    }
    active_worker_ = 0;
    pc = caller_pc_;
    constexpr uint64_t success = 4;
    if (failed(uc_context_restore(cpu_,caller_.ptr)) ||
        failed(uc_reg_write(cpu_,UC_ARM64_REG_X0,&success))) return Fault::instruction;
    return Fault::none;
}

// Host implementations of the offline worker and graphics backends in the
// pinned 3.6.1 build. The guest owns the UI, filesystem scan and next-load ABI.
Fault Cpu::menu_call(uint64_t& pc) {
    auto& menu = *exec_.menu;
    const uint64_t offset = library_call_ - (exec_.entry - 0x80);
    const auto call = library_call_;
    library_call_ = 0;
    uint64_t x0 = 0, x1 = 0;
    if (failed(uc_reg_read(cpu_, UC_ARM64_REG_X0, &x0)) ||
        failed(uc_reg_read(cpu_, UC_ARM64_REG_X1, &x1)) ||
        failed(uc_reg_read(cpu_, UC_ARM64_REG_LR, &pc))) return Fault::instruction;
    // EdiZon draws directly into the linear RGBA buffer returned by libnx.
    // Enter and leave only at the pinned framebuffer ABI boundaries.
    if (!menu.loader) {
        const auto api=std::find(fb_.begin(),fb_.end(),call)-fb_.begin();
        auto reg = [&](int i) {
            uint64_t v=0;
            uc_reg_read(cpu_,UC_ARM64_REG_X0+i,&v);
            return static_cast<unsigned>(v);
        };
        switch(api) {
            case Create:
                if (reg(2)!=1280 || reg(3)!=720 || reg(4)!=1) return Fault::map;
                menu.graphics=true;
                x0=0; break;
            case Linear: x0=0; break;
            case Close: menu.graphics=false; x0=0; break;
            case Begin: {
                if(!menu.graphics) return Fault::map;
                const uint32_t stride=1280*4;
                if (x1 && failed(uc_mem_write(cpu_,x1,&stride,4))) return Fault::map;
                x0=MenuSession::surface;
                break;
            }
            case End: {
                if(!menu.graphics) return Fault::map;
                ++menu.frames;
                waits_=0;
                if (buttons_ && !menu.continuous) {
                    buttons_=0;
                    menu.input(0);
                    if (!tasks_.empty()) switching_=true;
                    break;
                }
                int event=menu.present("",menu.frames,0);
                if (event<0) return Fault::stopped;
                buttons_=event;
                menu.input(event);
                if (!tasks_.empty()) switching_=true;
                break;
            }
            default: return Fault::instruction;
        }
        return failed(uc_reg_write(cpu_, UC_ARM64_REG_X0, &x0)) ? Fault::instruction : Fault::none;
    }
    switch (offset) {
        case 0x213b0: {
            char message[256]{};
            uint64_t sp = 0;
            if (uc_reg_read(cpu_,UC_ARM64_REG_SP,&sp) == UC_ERR_OK &&
                uc_mem_read(cpu_,sp+0x140,message,255) == UC_ERR_OK) exec_.diagnostic = message;
            return Fault::guest_break;
        }
        case 0x1916a0:
        case 0x191720:
        case 0x191460:
        case 0x191520:
        case 0x1914c0:
            return schedule(offset,pc,x0,x1);
        case 0x8f30: // Offline netloader backend, no socket or listener is created.
            x0 = 0;
            break;
        case 0xba30: // graphicsInit
            if (!menu.activated || x0 != 1280 || x1 != 720) return Fault::map;
            menu.graphics = true;
            break;
        case 0xbcb0: // graphicsExit
            menu.graphics = false;
            break;
        case 0xbd10: { // graphicsFrameBegin
            const uint32_t stride = 1280 * 4;
            if (!menu.graphics || failed(uc_mem_write(cpu_,x0,&stride,sizeof(stride)))) return Fault::map;
            x0 = MenuSession::surface;
            break;
        }
        case 0xbd60: { // graphicsFrameEnd
            if (!menu.graphics) return Fault::map;
            ++menu.frames;
            if (buttons_) buttons_ = 0;
            else {
                const int event = present_menu();
                if (event == -2) return Fault::guest_memory;
                if (event < 0 || menu.stopped()) return Fault::stopped;
                buttons_ = static_cast<unsigned>(event);
            }
            menu.input(buttons_);
            break;
        }
        default: return Fault::instruction;
    }
    return failed(uc_reg_write(cpu_, UC_ARM64_REG_X0, &x0)) ? Fault::instruction : Fault::none;
}

Fault Cpu::switch_task(uint64_t& pc) {
    switching_=false;
    auto& old=tasks_[active_task_];
    auto next=tasks_.upper_bound(active_task_);
    while(next!=tasks_.end() && (!next->second.ready || next->second.done || next->second.condition)) ++next;
    uint32_t id=requested_ ? requested_ : next==tasks_.end()?0:next->first;
    requested_=0;
    if(id==active_task_) return Fault::none;
    if ((!old.cpu.ptr && failed(uc_context_alloc(cpu_,&old.cpu.ptr))) ||
        failed(uc_context_save(cpu_,old.cpu.ptr)) ||
        failed(uc_mem_read(cpu_,exec_.tls,old.tls.data(),old.tls.size()))) return Fault::map;
    active_task_=id;
    auto& task=tasks_[id];
    if(failed(uc_mem_write(cpu_,exec_.tls,task.tls.data(),task.tls.size()))) return Fault::map;
    if(task.mutex && !task.condition) {
        uint32_t owner=0;
        if(failed(uc_mem_read(cpu_,task.mutex,&owner,4)) || owner ||
           failed(uc_mem_write(cpu_,task.mutex,&id,4))) return Fault::guest_memory;
        task.mutex=0;
    }
    if(task.cpu.ptr) {
        if(failed(uc_context_restore(cpu_,task.cpu.ptr)) || failed(uc_reg_read(cpu_,UC_ARM64_REG_PC,&pc))) return Fault::map;
    } else {
        pc=task.entry;
        if(failed(uc_reg_write(cpu_,UC_ARM64_REG_SP,&task.sp)) || failed(uc_reg_write(cpu_,UC_ARM64_REG_X0,&task.arg))) return Fault::map;
    }
    return Fault::none;
}

Fault Cpu::run(const std::vector<CpuRegion>& regions) {
    if (failed(uc_open(UC_ARCH_ARM64, UC_MODE_ARM, &cpu_))) return Fault::map;
    for (const auto& region : regions) {
        if (!load_region(region)) return Fault::map;
    }
    if (failed(uc_reg_write(cpu_, UC_ARM64_REG_SP, &exec_.stack)) ||
        failed(uc_reg_write(cpu_, UC_ARM64_REG_LR, &exec_.return_address)) ||
        failed(uc_reg_write(cpu_, UC_ARM64_REG_TPIDRRO_EL0, &exec_.tls))) return Fault::map;
    for (unsigned i = 0; i < exec_.registers.size(); ++i) {
        if (failed(uc_reg_write(cpu_, UC_ARM64_REG_X0 + i, &exec_.registers[i]))) return Fault::map;
    }
    uc_hook interrupt_hook{}, block_hook{};
    if (failed(uc_hook_add(cpu_, &interrupt_hook, UC_HOOK_INTR, reinterpret_cast<void*>(on_interrupt), this, 1, 0)) ||
        (!exec_.menu && failed(uc_hook_add(cpu_, &block_hook, UC_HOOK_BLOCK, reinterpret_cast<void*>(on_block), this, 1, 0)))) return Fault::map;
    if (exec_.menu && !exec_.menu->loader) {
        if (exec_.menu->game()) {
            // Resolve all five libnx linear framebuffer entry points together.
            // Match the compiled library, independent of its position in .text.
            constexpr uint32_t variants[][FbCount][6]={{
                {0xa9a47bfd,0x910003fd,0xa90573fb,0xb4000500,0xa90153f3,0xaa0003f3},
                {0xb40003e0,0xa9be7bfd,0x910003fd,0xa90153f3,0xaa0003f3,0x39413001},
                {0xb40003e0,0xa9be7bfd,0x910003fd,0xa90153f3,0xaa0003f3,0x39413000},
                {0xa9bd7bfd,0x910003fd,0xa90153f3,0xaa0003f3,0x39413000,0x360002e0},
                {0xa9bc7bfd,0x910003fd,0xa90153f3,0xaa0003f3,0x39413000,0x360004a0}
            },{
                {0xb40011e0,0xa9a47bfd,0x910003fd,0xa90153f3,0xaa0003f3,0xaa0103e0},
                {0xb40003e0,0x39413002,0xaa0003e1,0x52822b20,0x36000082,0xf9401822},
                {0xb4000400,0x39413001,0x360003c1,0xa9be7bfd,0xaa0003e1,0x910003fd},
                {0xaa0103e4,0x39413001,0x36000321,0xaa0003e3,0xa9bd7bfd,0xd2800002},
                {0xa9bc7bfd,0x910003fd,0xa90153f3,0xaa0003f3,0x39413000,0x36000aa0}
            }};
            const auto& text=regions.front();
            if (!text.initial || text.address!=exec_.entry || text.size!=exec_.menu->ro_start) return Fault::map;
            for(const auto& entry:variants) {
                std::array<uint64_t,FbCount> symbols{};
                for (size_t i=0;i+sizeof(entry[0])<=text.size;i+=4) {
                    for (unsigned j=0;j<FbCount;j++) {
                        if (!std::memcmp(text.initial+i,entry[j],sizeof(entry[j]))) {
                            if(symbols[j]) return Fault::image;
                            symbols[j]=text.address+i;
                        }
                    }
                }
                if (std::find(symbols.begin(),symbols.end(),0)==symbols.end()) {
                    fb_=symbols;
                    break;
                }
            }
            if (!fb_[Create]) {
                exec_.diagnostic="Unsupported display library";
                return Fault::image;
            }
        } else {
            const auto address=exec_.entry-0x80+exec_.menu->fb_create;
            fb_={address,address-0xf0,address-0x60,address+0x290,address+0x310};
        }
        for (auto address : fb_) {
            uc_hook hook{};
            if (failed(uc_hook_add(cpu_, &hook, UC_HOOK_CODE, reinterpret_cast<void*>(on_library),this,address,address))) return Fault::map;
        }
    }
    if (exec_.menu && exec_.menu->loader && !exec_.menu->system_entry) {
        for (unsigned offset : {0x213b0,0x8f30,0x1916a0,0x191720,0x191460,0x191520,0x1914c0,
                                0xba30,0xbcb0,0xbd10,0xbd60}) {
            uc_hook hook{};
            const auto address = exec_.entry - 0x80 + offset;
            if (failed(uc_hook_add(cpu_, &hook, UC_HOOK_CODE, reinterpret_cast<void*>(on_library),
                                   this, address, address))) return Fault::map;
        }
    }
    uint64_t pc = exec_.entry;
    for (;;) {
        const auto result = uc_emu_start(cpu_, pc, exec_.return_address, kWallBudgetMicros, exec_.menu ? 0 : 4000000);
        if (fault_ != Fault::none || exec_.exited()) return fault_;
        if (failed(uc_reg_read(cpu_, UC_ARM64_REG_PC, &pc))) return Fault::instruction;
        if (failed(result)) {
            exec_.diagnostic += " at guest PC " + std::to_string(pc);
            return Fault::instruction;
        }
        if (exec_.menu && (exec_.menu->stopped() || exec_.stopped())) return Fault::stopped;
        if (switching_) {
            auto result=switch_task(pc);
            if(result!=Fault::none) return result;
            continue;
        }
        // The original NSO has mapped the checked NRO and actually branched
        // to its entry. Start the NRO in its own emulated address space.
        if (library_call_ && library_call_==code_base_) {
            exec_.menu->handoff=true;
            exec_.registers[0]=0;
            return Fault::none;
        }
        if (library_call_) {
            const auto status = menu_call(pc);
            if(switching_ && status==Fault::none) {
                if(failed(uc_reg_write(cpu_,UC_ARM64_REG_PC,&pc))) return Fault::instruction;
                auto res=switch_task(pc);
                if(res!=Fault::none) return res;
            }
            if (status != Fault::none) return status;
            continue;
        }
        if (active_worker_ && pc == exec_.return_address) {
            const auto status = worker_return(pc);
            if (status != Fault::none) return status;
            continue;
        }
        if (!exec_.waiting_for_button) break;
        // Waiting for a player is outside the guest CPU slice. Only a real input starts another slice.
        const auto resumed = exec_.resume_button();
        if (resumed != Fault::none) return resumed;
        if (failed(uc_reg_write(cpu_, UC_ARM64_REG_X0, &exec_.registers[0]))) return Fault::instruction;
    }
    if (pc != exec_.return_address) {
        exec_.diagnostic += " at guest PC " + std::to_string(pc);
        return Fault::budget;
    }
    return failed(uc_reg_read(cpu_, UC_ARM64_REG_X0, &exec_.registers[0])) ? Fault::instruction : Fault::none;
}
}

Fault run_compat_cpu(const std::vector<CpuRegion>& regions, CpuExecution& execution) {
    return Cpu(execution).run(regions);
}
}
