// SPDX-License-Identifier: MIT
#pragma once
#include <array>
#include <cstddef>
#include <cstdint>
#include <string_view>

namespace hnr {
constexpr uint32_t kernel_result(uint32_t description) { return (description << 9) | 1; }

class IpcSession {
public:
    static constexpr unsigned page_size = 0x1000;
    uint32_t connect(std::string_view port, uint64_t& out_handle);
    uint32_t close(uint64_t handle);
    uint32_t send(uint64_t handle, uint8_t* buffer, size_t size);

private:
    enum class Endpoint { closed, sm, set };
    struct Entry { Endpoint endpoint = Endpoint::closed; bool initialized = false; bool disconnected = false; };
    std::array<Entry, 8> handles_{};
    unsigned allocated_ = 0;

    Entry* lookup(uint64_t handle);
    uint32_t open(Endpoint endpoint, uint64_t& out_handle);
};
}
