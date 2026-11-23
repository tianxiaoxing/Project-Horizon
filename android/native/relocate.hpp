// SPDX-License-Identifier: MIT
#pragma once
#include <cstddef>
#include <cstdint>
#include <vector>

namespace hnr {
struct RelativeFixup {
    size_t destination;
    uint64_t image_offset;
};

struct RelocationLayout {
    size_t mod0, ro_begin, data_begin, file_size, memory_end;
};

// Reads immutable file bytes. All writes are deferred until the full plan is valid.
bool read_relative_fixups(const uint8_t* image, const RelocationLayout& layout,
                          std::vector<RelativeFixup>& fixups);
}
