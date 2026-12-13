// SPDX-License-Identifier: MIT
// Test-only stdin worker linked against the APK's libhnr_runtime.so. No socket,
// external provider or on-device output file. Hex keeps ADB stdin binary-safe.
#include "../native/nvn_resources.h"
#include <cstdio>
#include <vector>

static int digit(int c) {
    if ('0' <= c && c <= '9') return c - '0';
    if ('A' <= c && c <= 'F') return c - 'A' + 10;
    return -1;
}
static bool read_bytes(void* dst, size_t size) {
    auto* p = static_cast<uint8_t*>(dst);
    while (size--) {
        int a = digit(std::getchar()), b = digit(std::getchar());
        if (a < 0 || b < 0) return false;
        *p++ = uint8_t((a << 4) | b);
    }
    return true;
}
static void reply(int count, const void* data, size_t size) {
    const char* digits = "0123456789ABCDEF";
    auto* p = static_cast<const uint8_t*>(data);
    std::vector<char> hex(size*2+1);
    for (size_t i=0; i<size; ++i) {
        hex[2*i] = digits[p[i] >> 4];
        hex[2*i+1] = digits[p[i] & 15];
    }
    std::printf("%d %s\n", count, hex.data());
    std::fflush(stdout);
}

int main() {
    std::puts("HNR resources v1");
    std::fflush(stdout);
    uint32_t kind;
    while (read_bytes(&kind, sizeof(kind))) {
        if (kind == 1) {
            uint32_t info[2];
            if (!read_bytes(info, sizeof(info)) || info[0] > (4u<<20) || (info[0]&3) || info[1]>256) return 2;
            std::vector<uint32_t> code(info[0]/4);
            std::vector<HnrSlot> slots(info[1]);
            if (!read_bytes(code.data(), info[0]) || !read_bytes(slots.data(), info[1]*sizeof(HnrSlot))) return 3;
            int linked = hnr_link_spirv(code.data(), info[0], slots.data(), info[1]);
            if (linked < 0) return 4;
            reply(linked, code.data(), info[0]);
        } else if (kind == 2) {
            uint32_t a[8];
            if (!read_bytes(a, sizeof(a)) || a[0] > 65536 || a[1] > 65536) return 5;
            std::vector<uint8_t> src(a[0]), dst(a[1]);
            if (!read_bytes(src.data(), a[0])) return 6;
            if (hnr_untile_slice(src.data(),a[0],dst.data(),a[1],a[2],a[3],a[4],a[5],a[6],a[7])) return 7;
            reply(0, dst.data(), a[1]);
        } else return 8;
    }
    return std::feof(stdin) ? 0 : 9;
}
