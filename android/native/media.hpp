// SPDX-License-Identifier: MIT
#pragma once
#include "graphics.hpp"
#include "storage.hpp"
#include <cstddef>
#include <cstdint>
#include <vector>

namespace hnr {
constexpr unsigned kPcmRate = 16000;
constexpr unsigned kAudoutRate = 48000;
constexpr unsigned kAudoutChannels = 2;
constexpr size_t kPcmBlockMax = 4096;
constexpr size_t kAudoutSampleMax = 8192;
constexpr size_t kAudioPacketMax = 8 + 2 * kPcmBlockMax;
using PcmBlock = std::vector<int16_t>;

bool decode_pcm16(const uint8_t* bytes, size_t size, PcmBlock& output);
bool parse_pcm(const uint8_t* bytes, size_t size, PcmBlock& output);

class SessionPort : public VolumeStore {
public:
    virtual ~SessionPort() = default;
    virtual bool stopped() = 0;
    virtual uint32_t input() = 0;
    virtual int wait_button() { return -1; }
    virtual bool present(const GraphicsFrame& frame) = 0;
    virtual bool audio(const PcmBlock& samples, unsigned rate, unsigned channels) = 0;
    virtual uint64_t audio_played_frames() = 0;
    virtual void pace(uint64_t nanos) = 0;
};
}
