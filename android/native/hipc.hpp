// SPDX-License-Identifier: MIT
#pragma once
#include "media.hpp"
#include <array>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <string_view>

namespace hnr {
constexpr uint32_t kernel_result(uint32_t description) { return (description << 9) | 1; }
constexpr uint32_t kWaitTimedOut = kernel_result(117);

class IpcPort : public VolumeStore {
public:
    virtual ~IpcPort() = default;
    virtual const uint8_t* read(uint64_t address, size_t size) const = 0;
    virtual uint8_t* write(uint64_t address, size_t size) = 0;
    virtual bool audio(const PcmBlock& samples, unsigned rate, unsigned channels, uint64_t& end_frame) = 0;
    virtual uint64_t audio_played_frames() = 0;
};

class IpcSession {
public:
    static constexpr unsigned page_size = 0x1000;
    uint32_t connect(std::string_view port, uint64_t& out_handle);
    uint32_t close(uint64_t handle);
    uint32_t reset_signal(uint64_t handle, IpcPort& port);
    uint32_t poll_events(const uint64_t* handles, size_t count, IpcPort& port, uint64_t& index);
    uint32_t send(uint64_t handle, uint8_t* buffer, size_t size, IpcPort& port);

private:
    enum class Endpoint { closed, sm, set, audio_manager, audio_out, audio_event, fs };
    struct AudioBuffer { uint64_t tag = 0; uint64_t end_frame = 0; };
    struct AudioStream {
        bool started = false;
        bool signaled = false;
        std::array<AudioBuffer, 8> buffers{};
        size_t count = 0;
        size_t ready = 0;

        void update(uint64_t played);
        void detach();
    };
    enum class FsKind { closed, proxy, filesystem, file };
    struct FsObject { FsKind kind = FsKind::closed; Volume::Node* node = nullptr; uint32_t mode = 0; };
    struct FsDomain {
        std::array<FsObject, 32> objects{};
        size_t allocated = 1;
        bool initialized = false;
    };
    struct Entry {
        Endpoint endpoint = Endpoint::closed;
        bool initialized = false;
        bool disconnected = false;
        std::shared_ptr<AudioStream> audio;
        std::shared_ptr<FsDomain> fs;
    };
    std::array<Entry, 16> handles_{};
    Volume volume_;
    unsigned allocated_ = 0;

    uint32_t send_fs(Entry& entry, uint8_t* page, size_t size, IpcPort& port);
    Entry* lookup(uint64_t handle);
    uint32_t open(Endpoint endpoint, uint64_t& out_handle);
};
}
