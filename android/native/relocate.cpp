// SPDX-License-Identifier: MIT
#include "relocate.hpp"
#include <algorithm>
#include <optional>

namespace hnr {
namespace {
constexpr uint64_t kRelative = 1027;
constexpr size_t kFixupLimit = 4096;
constexpr size_t kDynamicLimit = 128;

uint64_t read_le(const uint8_t* bytes, size_t width) {
    uint64_t value = 0;
    for (size_t i = 0; i < width; ++i) value |= uint64_t(bytes[i]) << (i * 8);
    return value;
}

int64_t mod_offset(const uint8_t* image, size_t mod0, size_t field) {
    const auto bits = read_le(image + mod0 + field, 4);
    return int64_t(mod0) + int64_t(bits) - ((bits & 0x80000000) ? int64_t(1) << 32 : 0);
}

size_t file_region_end(const RelocationLayout& layout, uint64_t start) {
    if (start < layout.ro_begin || start >= layout.file_size) return 0;
    return start < layout.data_begin ? layout.data_begin : layout.file_size;
}

struct Table {
    std::optional<uint64_t> offset, bytes, stride;
};

bool valid_table(const Table& table, const RelocationLayout& layout, size_t stride) {
    const auto bytes = table.bytes.value_or(0);
    if (table.stride && *table.stride != stride) return false;
    if (bytes == 0) return !table.offset || *table.offset == 0;
    if (!table.offset || (*table.offset & 7) || (bytes % stride) || bytes / stride > kFixupLimit) {
        return false;
    }
    const auto end = file_region_end(layout, *table.offset);
    return end != 0 && bytes <= end - *table.offset;
}

bool read_tables(const uint8_t* image, const RelocationLayout& layout, uint64_t start,
                 Table& rela, Table& relr) {
    const auto end = file_region_end(layout, start);
    if (end == 0 || (start & 7)) return false;

    for (size_t entry = 0; entry < kDynamicLimit && end - start >= 16; ++entry, start += 16) {
        const auto tag = read_le(image + start, 8);
        const auto value = read_le(image + start + 8, 8);
        std::optional<uint64_t>* field = nullptr;
        switch (tag) {
            case 0: return true; // DT_NULL
            case 1: // DT_NEEDED
            case 22: return false; // DT_TEXTREL
            case 7: field = &rela.offset; break; // DT_RELA
            case 8: field = &rela.bytes; break; // DT_RELASZ
            case 9: field = &rela.stride; break; // DT_RELAENT
            case 35: field = &relr.bytes; break; // DT_RELRSZ
            case 36: field = &relr.offset; break; // DT_RELR
            case 37: field = &relr.stride; break; // DT_RELRENT
            case 17: // DT_REL
            case 18: // DT_RELSZ
            case 23: // DT_JMPREL
                if (value != 0) return false;
                break;
            default: break;
        }
        if (field) {
            if (field->has_value()) return false;
            *field = value;
        }
    }
    return false; // Missing terminator within the validated file region.
}

bool valid_write(uint64_t destination, const RelocationLayout& layout) {
    return (destination & 7) == 0 && destination >= layout.data_begin &&
           destination < layout.memory_end && layout.memory_end - destination >= 8;
}

bool append_fixup(std::vector<RelativeFixup>& fixups, const RelocationLayout& layout,
                  uint64_t destination, uint64_t image_offset) {
    if (!valid_write(destination, layout) || image_offset > layout.memory_end ||
        fixups.size() == kFixupLimit) return false;
    fixups.push_back({static_cast<size_t>(destination), image_offset});
    return true;
}
}

bool read_relative_fixups(const uint8_t* image, const RelocationLayout& layout,
                          std::vector<RelativeFixup>& fixups) {
    const auto bss_begin = mod_offset(image, layout.mod0, 8);
    const auto bss_end = mod_offset(image, layout.mod0, 12);
    if (bss_begin < static_cast<int64_t>(layout.file_size) || bss_end < bss_begin ||
        bss_end > static_cast<int64_t>(layout.memory_end)) return false;

    const auto dynamic = mod_offset(image, layout.mod0, 4);
    if (dynamic < 0) return false;
    Table rela, relr;
    if (!read_tables(image, layout, static_cast<uint64_t>(dynamic), rela, relr) ||
        !valid_table(rela, layout, 24) || !valid_table(relr, layout, 8)) return false;

    std::vector<RelativeFixup> pending;
    for (uint64_t i = 0; i < rela.bytes.value_or(0); i += 24) {
        const auto* row = image + *rela.offset + i;
        const uint64_t type = read_le(row + 8, 8);
        if (type == 0) continue;
        if (type != kRelative || !append_fixup(pending, layout, read_le(row, 8), read_le(row + 16, 8))) {
            return false;
        }
    }

    const auto add_relr = [&](uint64_t destination) {
        if (!valid_write(destination, layout)) return false;
        const auto offset = destination < layout.file_size ? read_le(image + destination, 8) : 0;
        return append_fixup(pending, layout, destination, offset);
    };
    uint64_t cursor = 0;
    for (uint64_t i = 0; i < relr.bytes.value_or(0); i += 8) {
        const uint64_t row = read_le(image + *relr.offset + i, 8);
        if ((row & 1) == 0) {
            if (!add_relr(row)) return false;
            cursor = row + 8;
        } else {
            if (cursor == 0) return false;
            for (unsigned bit = 1; bit < 64; ++bit) {
                if ((row & (uint64_t(1) << bit)) && !add_relr(cursor + (bit - 1) * 8)) return false;
            }
            cursor += 63 * 8;
        }
    }

    std::sort(pending.begin(), pending.end(), [](const auto& a, const auto& b) {
        return a.destination < b.destination;
    });
    if (std::adjacent_find(pending.begin(), pending.end(), [](const auto& a, const auto& b) {
        return a.destination == b.destination;
    }) != pending.end()) return false;
    fixups.swap(pending);
    return true;
}
}
