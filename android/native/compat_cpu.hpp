// SPDX-License-Identifier: MIT
#pragma once
#include "runtime.hpp"
#include <array>
#include <functional>
#include <vector>

namespace hnr {
using GuestRegisters = std::array<uint64_t, 16>;
enum CpuPermissions : unsigned { cpu_read = 1, cpu_write = 2, cpu_execute = 4 };
struct CpuRegion {
    uint64_t address;
    size_t size;
    unsigned permissions;
    const uint8_t* initial = nullptr;
    uint8_t* shared = nullptr;
};
struct CpuProtection { uint64_t address; size_t size; unsigned permissions; };

struct CpuExecution {
    uint64_t entry, stack, tls, return_address, heap;
    GuestRegisters& registers;
    std::function<Fault(unsigned)> service;
    std::function<size_t()> heap_size;
    std::function<std::optional<CpuProtection>()> protect;
    std::function<bool()> stopped;
    std::function<bool()> exited;
    std::string& diagnostic;
    bool& waiting_for_button;
    std::function<Fault()> resume_button;
    MenuSession* menu;
    std::function<uint8_t*(uint64_t, uint64_t)> shared_region;
};

Fault run_compat_cpu(const std::vector<CpuRegion>& regions, CpuExecution& execution);
}
