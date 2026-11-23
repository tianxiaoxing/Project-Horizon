// SPDX-License-Identifier: MIT
#pragma once
#include <cstddef>
#include <cstdint>
#include <vector>

namespace hnr {
enum class Fault {
    none, image, segment, mod0, entry, instruction, syscall, budget, map, protect
};
const char* fault_name(Fault fault);

// This plan may contain only register-only instructions using x0 through x7.
// It always ends in RET. Loaders for broader guests need a different executor.
struct ExitPlan {
    std::vector<uint32_t> code;
};
Fault compile_exit_plan(const uint8_t* image, size_t size, ExitPlan& plan);
uint32_t interpret_exit_plan(const ExitPlan& plan);
Fault execute_exit_plan_arm64(const ExitPlan& plan, uint32_t& result);
}
