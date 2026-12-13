// SPDX-License-Identifier: MIT
#pragma once
#include <stdint.h>

#if defined(_WIN32)
#define HNR_API extern "C" __declspec(dllexport)
#else
#define HNR_API extern "C" __attribute__((visibility("default")))
#endif

// A level is expressed in blocks (one texel for uncompressed formats).
// All offsets are relative to the supplied view, never a guest pointer.
HNR_API int hnr_untile_slice(const uint8_t* src, uint32_t src_size,
                          uint8_t* dst, uint32_t dst_size, uint32_t row_bytes,
                          uint32_t rows, uint32_t gob_height, uint32_t pitch_gobs,
                          uint32_t gob_depth, uint32_t z);

struct HnrSlot { uint32_t set, local, binding; };
// Link direct OpDecorate resources. Unlisted slots (arrays, UBOs, etc.) stay
// untouched. Returns number of rewritten bindings or a negative error code.
HNR_API int hnr_link_spirv(uint32_t* words, uint32_t size, const HnrSlot* map,
                           uint32_t count);
