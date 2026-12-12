// SPDX-License-Identifier: MIT
#pragma once
#include <cstddef>
#include <cstdint>
#include <vector>

namespace hnr {
constexpr uint32_t kFrameWidthMax = 192;
constexpr uint32_t kFrameHeightMax = 108;
constexpr size_t kFramePixelsMax = kFrameWidthMax * kFrameHeightMax;
constexpr unsigned kFrameMetadataInts = 3;
constexpr uint32_t kInputMask = 0xfff; // Directions, face and shoulder buttons, Start and Select.

struct Rectangle {
    uint32_t x, y, width, height, argb;
};

struct GraphicsFrame {
    uint32_t width = 0, height = 0, background = 0;
    std::vector<Rectangle> rectangles;
};

bool parse_graphics_frame(const uint8_t* bytes, size_t size, GraphicsFrame& frame);
std::vector<uint32_t> render_software(const GraphicsFrame& frame);
bool render_vulkan(const GraphicsFrame& frame, std::vector<uint32_t>& argb, bool headless_bgra = false);
}
