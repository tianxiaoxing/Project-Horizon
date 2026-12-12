// SPDX-License-Identifier: MIT
#include "compat_cpu.hpp"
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
        const auto fault = exec_.service(svc);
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
        if (exec_.waiting_for_button) uc_emu_stop(cpu_);
    } catch (const std::bad_alloc&) {
        stop(Fault::map);
    }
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
        failed(uc_hook_add(cpu_, &block_hook, UC_HOOK_BLOCK, reinterpret_cast<void*>(on_block), this, 1, 0))) return Fault::map;
    uint64_t pc = exec_.entry;
    for (;;) {
        const auto result = uc_emu_start(cpu_, pc, exec_.return_address, kWallBudgetMicros, exec_.instruction_budget);
        if (fault_ != Fault::none || exec_.exited()) return fault_;
        if (failed(uc_reg_read(cpu_, UC_ARM64_REG_PC, &pc))) return Fault::instruction;
        if (failed(result)) {
            exec_.diagnostic += " at guest PC " + std::to_string(pc);
            return Fault::instruction;
        }
        if (!exec_.waiting_for_button) break;
        // Waiting for a player is outside the guest CPU slice. Only a real input starts another slice.
        const auto resumed = exec_.resume_button();
        if (resumed != Fault::none) return resumed;
        if (failed(uc_reg_write(cpu_, UC_ARM64_REG_X0, &exec_.registers[0]))) return Fault::instruction;
    }
    if (pc != exec_.return_address) return Fault::budget;
    return failed(uc_reg_read(cpu_, UC_ARM64_REG_X0, &exec_.registers[0])) ? Fault::instruction : Fault::none;
}
}

Fault run_compat_cpu(const std::vector<CpuRegion>& regions, CpuExecution& execution) {
    return Cpu(execution).run(regions);
}
}
