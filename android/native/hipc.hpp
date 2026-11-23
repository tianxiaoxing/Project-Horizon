// SPDX-License-Identifier: MIT
#pragma once
#include "media.hpp"
#include <array>
#include <cstddef>
#include <cstdint>
#include <string_view>

namespace hnr {
constexpr uint32_t kernel_result(uint32_t description) { return (description << 9) | 1; }

class IpcPort {
public:
    virtual ~IpcPort() = default;
    virtual const uint8_t* read(uint64_t address, size_t size) const = 0;
    virtual uint8_t* write(uint64_t address, size_t size) = 0;
    virtual bool audio(const PcmBlock& samples, unsigned rate, unsigned channels) = 0;
};

class IpcSession {
public:
    static constexpr unsigned page_size = 0x1000;
    uint32_t connect(std::string_view port, uint64_t& out_handle);
    uint32_t close(uint64_t handle);
    uint32_t send(uint64_t handle, uint8_t* buffer, size_t size, IpcPort& port);

private:
    enum class Endpoint { closed, sm, set, audio_manager, audio_out };
    struct Entry {
        Endpoint endpoint = Endpoint::closed;
        bool initialized = false;
        bool disconnected = false;
        bool started = false;
        std::array<uint64_t, 8> released{};
        size_t release_count = 0;
    };
    std::array<Entry, 8> handles_{};
    unsigned allocated_ = 0;

    Entry* lookup(uint64_t handle);
    uint32_t open(Endpoint endpoint, uint64_t& out_handle);
};
}
