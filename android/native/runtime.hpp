// SPDX-License-Identifier: MIT
#pragma once
#include <cstddef>
#include <cstdint>
#include <string>

namespace hnr {
enum class Fault {
    none, image, segment, mod0, entry, instruction, syscall, budget, map, protect,
    debug_range, debug_quota, guest_memory, relocation
};
enum class Engine { interpreter, arm64 };
constexpr size_t kDebugLimit = 1024;

struct SessionResult {
    uint32_t exit_value = 0;
    std::string debug_output;
};

const char* fault_name(Fault fault);
Fault inspect_nro(const uint8_t* image, size_t size);
Fault run_nro(const uint8_t* image, size_t size, Engine engine, SessionResult& result);
}
