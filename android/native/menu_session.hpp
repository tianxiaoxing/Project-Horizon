// SPDX-License-Identifier: MIT
#pragma once
#include <cstdint>
#include <cstring>
#include <map>
#include <string>
#include <vector>

namespace hnr {
// Per-process backing for the tested loader, menu and local application profiles.
struct MenuSession {
    static constexpr uint64_t surface = 0x7200000000;
    static constexpr uint64_t next_load = surface + 0x400000;
    std::vector<uint8_t> hid = std::vector<uint8_t>(0x40000);
    std::vector<uint8_t> fonts = std::vector<uint8_t>(0x1100000);
    std::vector<uint8_t> framebuffer = std::vector<uint8_t>(pitch * height);
    std::vector<uint8_t> launch = std::vector<uint8_t>(4096);
    std::map<std::string,std::vector<uint8_t>> programs;
    uint32_t font_size = 0, keys_size = 0;
    static constexpr size_t keys_offset = 0x1000000;
    uint64_t sample = 0;
    unsigned frames = 0;
    int battery = -1;
    bool loader = true;
    // Page boundaries of a standalone, single-module NSO process.
    uint32_t ro_start=0, data_start=0, bss_size=0;
    bool game() const { return ro_start!=0; }
    bool system_entry = false, handoff = false;
    // libnx RGBA8, block height of 16 GOBs, padded to a whole block row.
    static constexpr unsigned width = 1280, height = 720, pitch = width * 4;
    static constexpr unsigned tiled_size = pitch * ((height + 127) & ~127u);
    bool frame_pending = false;
    int display_route = 0; // Application screen callback: 1 Vulkan, 2 unavailable, 3 mismatch.
    virtual void decode_surface(const uint8_t* tiled) { untile(tiled, framebuffer.data()); }
    static void untile(const uint8_t* tiled, uint8_t* pixels) {
        // Each 64-byte by 8-row GOB interleaves pairs of rows in 16-byte chunks.
        for (unsigned y = 0; y < height; ++y) {
            const auto row = (y / 128) * (128 * pitch) + ((y / 8) % 16) * 512 +
                ((y / 2) % 4) * 64 + (y % 2) * 16;
            for (unsigned x = 0; x < pitch; x += 16) {
                const auto offset = row + (x / 64) * 8192 + ((x / 32) % 2) * 256 + ((x / 16) % 2) * 32;
                std::memcpy(pixels + pitch * y + x, tiled + offset, 16);
            }
        }
    }
    bool self_exit = false, continuous = false;
    bool activated = false;
    bool graphics = false;
    virtual ~MenuSession() = default;
    // Present the guest's own RGBA surface and wait for the next HID event.
    virtual int present(const std::string& path, int position, int scroll) = 0;
    virtual bool stopped() = 0;
    void input(uint64_t buttons);
};
}
