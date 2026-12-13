// SPDX-License-Identifier: MIT
#pragma once
#include <android/native_window.h>
#include <memory>
#include <vulkan/vulkan.h>

namespace hnr {
struct RetailPresenter {
    uint32_t width{}, height{};
    virtual ~RetailPresenter() = default;
    virtual VkResult present(const uint8_t* frame, size_t pitch) = 0;
};
std::unique_ptr<RetailPresenter> open_presenter(ANativeWindow*, uint32_t w, uint32_t h, VkResult& error);
}
