// SPDX-License-Identifier: MIT
#include "media.hpp"
#include <utility>

namespace hnr {
namespace {
uint32_t word(const uint8_t* p) {
    return uint32_t(p[0]) | uint32_t(p[1]) << 8 | uint32_t(p[2]) << 16 | uint32_t(p[3]) << 24;
}
}

bool parse_pcm(const uint8_t* bytes, size_t size, PcmBlock& output) {
    constexpr uint32_t magic = 0x55414e48; // HNAU
    if (!bytes || size < 8 || word(bytes) != magic) return false;
    const uint32_t count = word(bytes + 4);
    if (count == 0 || count > kPcmBlockMax || size != 8 + count * 2) return false;
    return decode_pcm16(bytes + 8, size - 8, output);
}

bool decode_pcm16(const uint8_t* bytes, size_t size, PcmBlock& output) {
    if (!bytes || size == 0 || (size & 1) || size / 2 > kAudoutSampleMax) return false;
    const auto count = size / 2;
    PcmBlock samples;
    samples.reserve(count);
    for (size_t n = 0; n < count; ++n) {
        const uint32_t value = uint32_t(bytes[n * 2]) | uint32_t(bytes[n * 2 + 1]) << 8;
        samples.push_back(static_cast<int16_t>(int32_t(value) - ((value & 0x8000) ? 0x10000 : 0)));
    }
    output = std::move(samples);
    return true;
}
} // namespace hnr
