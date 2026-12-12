// SPDX-License-Identifier: MIT
#include "nvn.hpp"
#include <unicorn/unicorn.h>
#include <unicorn/arm64.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <string_view>

namespace hnr {
namespace {
// Dispatch targets are guest addresses, never host function pointers. This
// profile only exposes implemented calls. Unknown GetProcAddress returns null.
enum class Op : unsigned { resolve, begin, end, submit, finish, viewport, scissor,
                          depth_range, clear_color, clear_zs, lock, unlock, count };
constexpr std::string_view names[] = {
    "nvnDeviceGetProcAddress", "nvnCommandBufferBeginRecording", "nvnCommandBufferEndRecording",
    "nvnQueueSubmitCommands", "nvnQueueFinish", "nvnCommandBufferSetViewport",
    "nvnCommandBufferSetScissor", "nvnCommandBufferSetDepthRange", "nvnCommandBufferClearColor",
    "nvnCommandBufferClearDepthStencil"
};
constexpr uint64_t dispatch = 0x7000000000, page = 4096;
constexpr uint64_t target(Op op) { return dispatch + unsigned(op)*4; }
constexpr uint64_t stop_pc = dispatch + page - 4;
constexpr uint64_t base = 0x7100000000, scratch = 0x7200000000;
constexpr uint64_t cmd = scratch + 0x1000, queue = scratch + 0x3000, globals = scratch + 0x5000;
constexpr uint64_t context = scratch + 0x7000, fb = scratch + 0x8000, texture = scratch + 0x9000;
constexpr uint64_t rgba = scratch + 0xa000, view = scratch + 0xb000, private_data = scratch + 0xc000;
constexpr uint64_t stack = scratch + 0x40000;
constexpr uint32_t width = 1280, height = 720;

// The ABI adapter owns guest state, while Vulkan receives only checked values.
struct Queue {
    enum class State { idle, recording, closed, submitted };
    State state = State::idle;
    NvnBatch batch{width, height, {}};
    NvnClear raster{};
    uint64_t handle = 0;
    unsigned submissions = 0, finishes = 0;
    NvnReadback pixels;
    std::unique_ptr<NvnTarget> target;

    bool begin() {
        if (state != State::idle) return false;
        raster = {{0,0,width,height}, {0,0,width,height}, 0, 1, {}};
        batch.clears.clear();
        state = State::recording;
        return true;
    }
    bool region(Op op, uint64_t x, uint64_t y, uint64_t w, uint64_t h) {
        if (state != State::recording || x>=width || y>=height || !w || !h ||
            w>width-x || h>height-y) return false;
        auto& r = op==Op::viewport ? raster.viewport : raster.scissor;
        r = {uint32_t(x),uint32_t(y),uint32_t(w),uint32_t(h)};
        return true;
    }
    bool depth(float near_z, float far_z) {
        if (state != State::recording || !(near_z>=0 && near_z<=1 && far_z>=0 && far_z<=1)) return false;
        raster.near_z = near_z;
        raster.far_z = far_z;
        return true;
    }
    bool clear(const std::array<float,4>& color) {
        if (state!=State::recording || batch.clears.size()>=256) return false;
        for (float channel:color) if (!std::isfinite(channel)) return false;
        raster.rgba = color;
        batch.clears.push_back(raster);
        return true;
    }
    bool clear_zs(float z, uint64_t write_z, uint64_t value, uint64_t mask) {
        // The guest uses either no stencil write or the full byte. A partial
        // mask would require a masked draw, never silently turn it into 0xff.
        if (state!=State::recording || batch.clears.size()>=256 || write_z>1 ||
            (mask && mask!=255) || (!mask && !write_z) || !(z>=0 && z<=1)) return false;
        auto op=raster;
        op.write_depth=write_z;
        op.write_stencil=mask!=0;
        op.depth=z;
        op.stencil=uint8_t(value);
        batch.clears.push_back(op);
        return true;
    }
    uint64_t end() {
        if (state!=State::recording || batch.clears.empty()) return 0;
        state=State::closed;
        return ++handle;
    }
    bool submit(uint64_t token) {
        if (state!=State::closed || token!=handle || !target || !target->submit_batch(batch,pixels)) return false;
        ++submissions;
        state=State::submitted;
        return true;
    }
    bool finish() {
        // Synchronous offscreen submission has already waited on its Vulkan fence.
        if (state!=State::submitted) return false;
        ++finishes;
        state=State::idle;
        return true;
    }
};

// Only used for the SHA-256 pinned main modules. Entrypoints are functions in the
// customer's unmodified binary. No game instructions are shipped or patched.
// This is a component test with supplied objects, not an emulated process boot.
struct Layout {
    size_t ro, data, end, mapped, resolver, clear_fn, submit_fn, got, owner_slot, begin_slot;
};
constexpr Layout base_game{0x2aa7000,0x40e0000,0x4597990,0x4666000,0x2146180,0x910b2c,0x11c9ec0,
                           0x453ef68,0x45586f0,0x4541408};
constexpr Layout update_110{0x2b20000,0x41ad000,0x4672c50,0x472d000,0x21c52d0,0x9744ac,0x114b210,
                           0x4617f78,0x4631878,0x461a410};

class Trial : private Layout {
    uc_engine* cpu = nullptr;
    Queue q;
    bool locked = false;
    unsigned requests = 0, matched = 0, scissors = 0, viewports = 0, depths = 0, clears = 0, depth_stencil = 0;
    uint64_t bound = 0;
    const char* fault = nullptr;
    template<typename T> bool put(uint64_t where,const T& value) {
        return uc_mem_write(cpu,where,&value,sizeof(value))==UC_ERR_OK;
    }
    template<typename T> bool get(uint64_t where,T& value) {
        return uc_mem_read(cpu,where,&value,sizeof(value))==UC_ERR_OK;
    }
    static uint64_t word(const uint8_t* data) {
        uint64_t out;
        std::memcpy(&out,data,8);
        return out;
    }
    bool relocate(const uint8_t* image) {
        // Only the title's .got and .got.plt are needed. Resolve local RELATIVE
        // entries and the three external symbols reached by the submit routine.
        uint64_t rela=0, bytes=0, plt=0, plt_bytes=0, symbols=0, strings=0;
        if (std::memcmp(image+8,"MOD0",4)) return false;
        uint32_t dyn;
        std::memcpy(&dyn,image+12,4);
        if (dyn>end-8-128*16) return false;
        for (size_t p=8+dyn,i=0;i<128;++i,p+=16) {
            auto tag=word(image+p), value=word(image+p+8);
            if (!tag) break;
            if (tag==7) rela=value;
            if (tag==8) bytes=value;
            if (tag==23) plt=value;
            if (tag==2) plt_bytes=value;
            if (tag==6) symbols=value;
            if (tag==5) strings=value;
        }
        if (!strings || strings>=data || !symbols || symbols>=data) return false;
        unsigned imports=0;
        for (auto range : {std::pair{rela,bytes}, std::pair{plt,plt_bytes}}) {
            if (range.first<ro || range.first>data || range.second>data-range.first || range.second%24) return false;
            for (size_t i=range.first;i<range.first+range.second;i+=24) {
                const auto dst=word(image+i), info=word(image+i+8), add=word(image+i+16);
                if (dst<got || dst>owner_slot) continue;
                if (uint32_t(info)==1027) {
                    if (add>=mapped || !put(base+dst,base+add)) return false;
                } else if (uint32_t(info)==1025 || uint32_t(info)==1026) {
                    const auto sym=symbols+(info>>32)*24;
                    if (sym>data-24) return false;
                    const auto off=strings+uint32_t(word(image+sym));
                    if (off>=data) return false;
                    auto* name=reinterpret_cast<const char*>(image+off);
                    const size_t len=strnlen(name,std::min<size_t>(128,data-off));
                    std::string_view key(name,len);
                    uint64_t addr=0;
                    if (key=="nvnPrivate0") addr=private_data;
                    if (key=="_ZN2nn2os9LockMutexEPNS0_9MutexTypeE") addr=target(Op::lock);
                    if (key=="_ZN2nn2os11UnlockMutexEPNS0_9MutexTypeE") addr=target(Op::unlock);
                    if (addr) {
                        if (!put(base+dst,addr)) return false;
                        ++imports;
                    }
                }
            }
        }
        return imports==3;
    }
    bool call(Op op) {
        uint64_t a[5]{};
        for (unsigned i=0;i<5;++i)
            if (uc_reg_read(cpu,UC_ARM64_REG_X0+i,&a[i])) return false;
        auto answer=[&](uint64_t value){return uc_reg_write(cpu,UC_ARM64_REG_X0,&value)==UC_ERR_OK;};
        if (op==Op::resolve) {
            char label[128]{};
            if (a[1]<base+ro || a[1]>base+data-sizeof(label) || !get(a[1],label)) return false;
            size_t n=strnlen(label,sizeof(label));
            if (n<4 || n==sizeof(label) || std::memcmp(label,"nvn",3)) return false;
            ++requests;
            for (unsigned i=0;i<std::size(names);++i) {
                if (names[i]==std::string_view(label,n)) {
                    bound|=uint64_t(1)<<i;
                    ++matched;
                    return answer(target(Op(i)));
                }
            }
            return answer(0);
        }
        if (op==Op::lock || op==Op::unlock) {
            if (a[0]!=globals+0xf8 || locked==(op==Op::lock)) return false;
            locked=!locked;
            return true;
        }
        if (op==Op::submit) {
            uint64_t token=0;
            return a[0]==queue && a[1]==1 && get(a[2],token) && q.submit(token);
        }
        if (op==Op::finish) return a[0]==queue && q.finish();
        if (a[0]!=cmd) return false;
        switch (op) {
            case Op::begin: return q.begin();
            case Op::end: {
                uint64_t token=q.end();
                return token && answer(token);
            }
            case Op::viewport:
            case Op::scissor:
                if (!q.region(op,a[1],a[2],a[3],a[4])) return false;
                if (op==Op::viewport) ++viewports; else ++scissors;
                return true;
            case Op::depth_range: {
                float near_z=0, far_z=0;
                if (uc_reg_read(cpu,UC_ARM64_REG_S0,&near_z) || uc_reg_read(cpu,UC_ARM64_REG_S1,&far_z) ||
                    !q.depth(near_z,far_z)) return false;
                ++depths;
                return true;
            }
            case Op::clear_color: {
                std::array<float,4> c{};
                if (a[1]!=0 || a[3]!=15 || !get(a[2],c) || !q.clear(c)) return false;
                ++clears;
                return true;
            }
            case Op::clear_zs: {
                float z=0;
                if (uc_reg_read(cpu,UC_ARM64_REG_S0,&z) || !q.clear_zs(z,a[1],a[2],a[3])) return false;
                ++depth_stencil;
                return true;
            }
            default: return false;
        }
    }
    static void invoke(uc_engine* cpu,uint64_t pc,uint32_t,void* arg) {
        auto& self=*static_cast<Trial*>(arg);
        const auto index=(pc-dispatch)/4;
        try {
            if (index<unsigned(Op::count) && self.call(Op(index))) return;
            self.fault=index<std::size(names) ? names[index].data() : "mutex";
        } catch (const std::bad_alloc&) { self.fault="memory"; }
        uc_emu_stop(cpu);
    }
    bool run(uint64_t entry,std::initializer_list<uint64_t> args) {
        unsigned i=0;
        for (auto v:args) if (uc_reg_write(cpu,UC_ARM64_REG_X0+i++,&v)) return false;
        if (uc_reg_write(cpu,UC_ARM64_REG_SP,&stack) || uc_reg_write(cpu,UC_ARM64_REG_LR,&stop_pc)) return false;
        auto err=uc_emu_start(cpu,entry,stop_pc,2000000,30000);
        uint64_t pc=0;
        if (err!=UC_ERR_OK) fault=uc_strerror(err);
        return !fault && !uc_reg_read(cpu,UC_ARM64_REG_PC,&pc) && pc==stop_pc;
    }
    bool initialize(const uint8_t* image) {
        // Read-only code, isolated writable state, no guest syscalls or native execution.
        if (uc_open(UC_ARCH_ARM64,UC_MODE_ARM,&cpu) ||
            uc_mem_map_ptr(cpu,base,ro,UC_PROT_READ|UC_PROT_EXEC,const_cast<uint8_t*>(image)) ||
            uc_mem_map_ptr(cpu,base+ro,data-ro,UC_PROT_READ,const_cast<uint8_t*>(image+ro)) ||
            uc_mem_map(cpu,base+data,mapped-data,UC_PROT_READ|UC_PROT_WRITE) ||
            uc_mem_write(cpu,base+data,image+data,end-data) ||
            uc_mem_map(cpu,scratch,stack-scratch,UC_PROT_READ|UC_PROT_WRITE) ||
            uc_mem_map(cpu,dispatch,page,UC_PROT_READ|UC_PROT_EXEC)) return false;
        std::array<uint32_t,unsigned(Op::count)> returns;
        returns.fill(0xd65f03c0); // AArch64 RET for each HNR entry
        uc_hook hook{};
        if (!put(dispatch,returns) || uc_hook_add(cpu,&hook,UC_HOOK_CODE,reinterpret_cast<void*>(invoke),this,
                                                 dispatch,dispatch+sizeof(returns)-1)) return false;
        if (!relocate(image)) { fault="GOT"; return false; }
        uint64_t owner=0;
        const std::array<float,6> bounds{width,height,0,0,width,height};
        return get(base+owner_slot,owner) && owner>=base+data && owner<=base+mapped-8 && put(owner,globals) &&
               put(globals+0x38,queue) && put(context+0xb8,cmd) && put(fb+0x20,texture) &&
               put(fb+0x60,texture+0x400) && put(fb+8,bounds);
    }
    bool clear(float x,float y,float right,float bottom,const std::array<float,4>& color,
               uint32_t flags,float depth,uint8_t stencil) {
        const std::array<float,7> region{x,y,right,bottom,0,0,1};
        return put(view+8,region) && put(rgba,color) && !uc_reg_write(cpu,UC_ARM64_REG_S0,&depth) &&
               run(base+clear_fn,{fb,context,0,flags,rgba,stencil,view});
    }
    std::string fail(const char* stage) const {
        return std::string("未通过 · ")+stage+" · "+(fault?fault:"状态或布局不匹配")+
               " · 请求 "+std::to_string(requests)+" · 绑定 "+std::to_string(matched)+
               " · 清屏 "+std::to_string(clears)+" · 提交 "+std::to_string(q.submissions);
    }
public:
    explicit Trial(const Layout& layout) : Layout(layout) {}
    ~Trial() { if (cpu) uc_close(cpu); }
    std::string test(const uint8_t* image,size_t length) {
        if (length!=end || !initialize(image)) return fail("程序映射");
        // The original title's own procedure-table loader calls the resolver.
        if (!run(base+resolver,{0,target(Op::resolve)}) || bound!=(uint64_t(1)<<std::size(names))-1)
            return fail("NVN 函数表");
        uint64_t slot=0,begin=0;
        if (!get(base+begin_slot,slot) || !get(slot,begin) || begin!=target(Op::begin) ||
            !run(begin,{cmd})) return fail("开始录制");
        q.target=open_nvn_target(width,height);
        if (!q.target) return fail("Vulkan 颜色与深度模板附件");
        for (unsigned pass=0;pass<2;++pass) {
            const unsigned left=pass?720:80;
            // Clear all three aspects. The inset changes only depth on the first
            // submission, only stencil on the second, in addition to its color.
            const std::array<float,4> tint{pass?0.f:1.f,pass?1.f:0.f,0,1};
            if (!clear(0,0,width,height,{0,0,1,1},7,1.f,0x39) ||
                !clear(left,96,left+320,272,tint,pass?5:3,0.25f,0x84))
                return fail("视口和清屏");
            if (!run(base+submit_fn,{0,context}) || locked || q.finishes!=pass+1 || q.state!=Queue::State::recording)
                return fail("NVN 队列");
            if (q.pixels.argb.size()!=width*height || q.pixels.depth.size()!=width*height ||
                q.pixels.stencil.size()!=width*height) return fail("Vulkan 回读");
            for (unsigned y=0;y<height;++y) for (unsigned x=0;x<width;++x) {
                const bool inset=x>=left && x<left+320 && y>=96 && y<272;
                uint32_t expected=inset?(pass?0xff00ff00u:0xffff0000u):0xff0000ffu;
                const size_t i=y*width+x;
                if (q.pixels.argb[i]!=expected) return fail("颜色核对");
                if (!(std::abs(q.pixels.depth[i]-(inset&&!pass?0.25f:1.f))<=1e-7f)) return fail("深度核对");
                if (q.pixels.stencil[i]!=(inset&&pass?0x84:0x39)) return fail("模板核对");
            }
        }
        if (scissors!=4 || viewports!=4 || depths!=4 || clears!=4 || depth_stencil!=4 || q.submissions!=2) return fail("命令计数");
        return "通过 · main 请求 "+std::to_string(requests)+" · 已绑定 "+std::to_string(matched)+
               " · 视口/裁剪/深度范围/颜色清除/深度模板清除各 4 · 队列提交 2 · 1280×720 × 2 颜色、深度和模板核对一致";
    }
};
}
std::string replay_nvn(const uint8_t* image,size_t length) {
    Trial trial(length==update_110.end ? update_110 : base_game);
    return trial.test(image,length);
}
}
