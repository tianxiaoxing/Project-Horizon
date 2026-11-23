// SPDX-License-Identifier: MIT
#include "graphics.hpp"
#include <algorithm>
#include <utility>

namespace hnr {
namespace {
constexpr uint32_t kFrameMagic = 0x52464e48; // HNFR in little endian.
constexpr size_t kHeaderBytes = 20;
constexpr size_t kRectangleBytes = 20;
constexpr size_t kRectangleLimit = 16;

uint32_t read32(const uint8_t* p) {
    return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}
}

bool parse_graphics_frame(const uint8_t* bytes, size_t size, GraphicsFrame& frame) {
    if (!bytes || size < kHeaderBytes || read32(bytes) != kFrameMagic) return false;
    const uint32_t count = read32(bytes + 12);
    if (count > kRectangleLimit || size != kHeaderBytes + count * kRectangleBytes) return false;

    GraphicsFrame candidate{read32(bytes + 4), read32(bytes + 8), read32(bytes + 16), {}};
    if (candidate.width == 0 || candidate.height == 0 ||
        candidate.width > kFrameWidthMax || candidate.height > kFrameHeightMax) return false;
    // Opaque colors make Vulkan readback and Android bitmap compositing agree.
    if ((candidate.background >> 24) != 0xff) return false;
    for (size_t n = 0; n < count; ++n) {
        const auto* p = bytes + kHeaderBytes + n * kRectangleBytes;
        Rectangle rect{read32(p), read32(p + 4), read32(p + 8), read32(p + 12), read32(p + 16)};
        if (rect.x >= candidate.width || rect.y >= candidate.height ||
            rect.width == 0 || rect.height == 0 ||
            rect.width > candidate.width - rect.x || rect.height > candidate.height - rect.y ||
            (rect.argb >> 24) != 0xff) return false;
        candidate.rectangles.push_back(rect);
    }
    frame = std::move(candidate);
    return true;
}

std::vector<uint32_t> render_software(const GraphicsFrame& frame) {
    std::vector<uint32_t> output(size_t(frame.width) * frame.height, frame.background);
    for (const auto& rect : frame.rectangles) {
        for (uint32_t y = rect.y; y < rect.y + rect.height; ++y) {
            std::fill_n(output.begin() + size_t(y) * frame.width + rect.x, rect.width, rect.argb);
        }
    }
    return output;
}
} // namespace hnr
