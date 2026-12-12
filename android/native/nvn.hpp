// SPDX-License-Identifier: MIT
#pragma once
#include <array>
#include <cstdint>
#include <cstddef>
#include <string>
#include <memory>
#include <vector>

namespace hnr {
// Host representation of the supported NVN raster operations. Coordinates
// are in the guest's lower-left convention until Vulkan command recording.
struct NvnRegion {
    uint32_t x, y, width, height;
};
struct NvnClear {
    NvnRegion viewport, scissor;
    float near_z, far_z;
    std::array<float,4> rgba;
    // A color clear or one depth/stencil clear with independent write enables.
    bool write_depth = false, write_stencil = false;
    float depth = 0;
    uint8_t stencil = 0;
};
struct NvnBatch {
    uint32_t width, height;
    std::vector<NvnClear> clears;
};
struct NvnReadback {
    std::vector<uint32_t> argb;
    std::vector<float> depth;
    std::vector<uint8_t> stencil;
};
struct NvnTarget {
    virtual ~NvnTarget() = default;
    virtual bool submit_batch(const NvnBatch& list, NvnReadback& result) = 0;
};
std::unique_ptr<NvnTarget> open_nvn_target(uint32_t width, uint32_t height);
std::string replay_nvn(const uint8_t* image, size_t length);
}
