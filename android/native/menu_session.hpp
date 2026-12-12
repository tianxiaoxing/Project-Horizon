// SPDX-License-Identifier: MIT
#pragma once
#include <cstdint>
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
    std::vector<uint8_t> framebuffer = std::vector<uint8_t>(1280 * 720 * 4);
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
    static constexpr unsigned fb_create = 0x276330; // libnx framebufferCreate in EdiZon SE 3.8.37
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
