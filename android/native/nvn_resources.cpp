// SPDX-License-Identifier: MIT
#include "nvn_resources.h"

int hnr_untile_slice(const uint8_t* src, uint32_t src_size, uint8_t* dst,
                  uint32_t dst_size, uint32_t row_bytes, uint32_t rows,
                  uint32_t gob_height, uint32_t pitch_gobs,
                  uint32_t gob_depth, uint32_t z) {
    if (!src || !dst || !row_bytes || row_bytes > (1u << 20) || !rows ||
        rows > 65536 || !gob_height || gob_height > 32 || (gob_height & (gob_height - 1)) ||
        pitch_gobs < (row_bytes + 63) / 64 || pitch_gobs > 32768 || !gob_depth ||
        gob_depth > 32 || (gob_depth & (gob_depth - 1)) || z >= 65536) return -1;
    const uint32_t stride = (row_bytes + 3) & ~3u;
    // 64 bytes x 8 rows per GOB. Z slices are interleaved within each tile.
    // Consecutive 16-byte lanes alternate between
    // pairs of rows. The last GOB may only be partially mapped by an NVN view.
    auto offset = [=](uint32_t x, uint32_t y) -> uint64_t {
        const uint32_t bands = (rows + 8 * gob_height - 1) / (8 * gob_height);
        uint64_t band = uint64_t(z / gob_depth) * bands + y / (8 * gob_height);
        uint64_t tile = band * pitch_gobs + x / 64;
        uint64_t gob = (tile * gob_depth + z % gob_depth) * gob_height + (y / 8) % gob_height;
        return gob * 512 + (x & 32) * 8 + (y & 6) * 32 +
               (x & 16) * 2 + (y & 1) * 16 + (x & 15);
    };
    if (uint64_t(stride) * rows > dst_size || offset(row_bytes - 1, rows - 1) >= src_size)
        return -2;
    for (uint32_t y = 0; y < rows; ++y, dst += stride) {
        uint32_t x = 0;
        for (; x + 16 <= row_bytes; x += 16)
            __builtin_memcpy(dst + x, src + offset(x, y), 16);
        for (; x < row_bytes; ++x) dst[x] = src[offset(x, y)];
        for (; x < stride; ++x) dst[x] = 0;
    }
    return 0;
}

int hnr_link_spirv(uint32_t* w, uint32_t size, const HnrSlot* map, uint32_t count) {
    // Accept the direct decorations emitted by the Maxwell translator. The
    // producer owns SPIR-V validation. Reject malformed spans and aliased maps
    // before changing any word, even if DescriptorSet follows Binding.
    if (!w || (size & 3) || size < 24 || w[0] != 0x07230203 || !w[3] ||
        w[4] || (count && !map) || count > 256) return -1;
    for (uint32_t i = 0; i < count; ++i)
        for (uint32_t j = 0; j < i; ++j)
            if (map[i].set == map[j].set && (map[i].local == map[j].local ||
                map[i].binding == map[j].binding)) return -2;
    uint32_t end = size / 4, first = end, last = 0;
    constexpr uint32_t decorate = 71, binding = 33, descriptor_set = 34;
    for (uint32_t i = 5; i < end;) {
        uint32_t n = w[i] >> 16;
        if (!n || n > end - i) return -3;
        if ((w[i] & 65535) == decorate) {
            if (n < 3 || !w[i+1] || w[i+1] >= w[3]) return -3;
            if (w[i+2] == binding || w[i+2] == descriptor_set) {
                if (n != 4) return -3;
                if (first == end) first = i;
                last = i + n;
            }
        }
        i += n;
    }
    int changed = 0;
    for (uint32_t i = first; i < last; i += w[i] >> 16) {
        if (w[i] != (4u << 16 | decorate) || w[i+2] != binding) continue;
        for (uint32_t j = first; j < last; j += w[j] >> 16) {
            if (w[j] != (4u << 16 | decorate) || w[j+1] != w[i+1] ||
                w[j+2] != descriptor_set) continue;
            for (uint32_t k = 0; k < count; ++k) {
                if (map[k].set != w[j+3] || map[k].local != w[i+3]) continue;
                if (w[i+3] != map[k].binding) ++changed;
                w[i+3] = map[k].binding;
                break;
            }
            break;
        }
    }
    return changed;
}
