// SPDX-License-Identifier: MIT
#pragma once
#include "media.hpp"
#include <cstddef>
#include <cstdint>
#include <optional>
#include <string>

namespace hnr {
enum class Fault {
    none, image, segment, mod0, entry, instruction, syscall, budget, map, protect,
    debug_range, debug_quota, guest_memory, relocation, stopped, pacing, guest_break
};
enum class Engine { interpreter, arm64, compatibility };
constexpr size_t kDebugLimit = 1024;

struct SessionResult {
    uint32_t exit_value = 0;
    std::string debug_output;
    std::optional<GraphicsFrame> frame;
    std::string diagnostic;
};

// Optional host-owned, page-sized exchange used by the bundled menu guest.
struct GuestExchange { uint8_t* bytes; size_t size; };

const char* fault_name(Fault fault);
Fault inspect_nro(const uint8_t* image, size_t size);
Fault inspect_compat_nro(const uint8_t* image, size_t size);
Fault run_nro(const uint8_t* image, size_t size, Engine engine, SessionResult& result,
              uint32_t buttons = 0, SessionPort* port = nullptr, GuestExchange* exchange = nullptr);
}
