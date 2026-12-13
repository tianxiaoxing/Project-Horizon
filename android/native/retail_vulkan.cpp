// SPDX-License-Identifier: MIT
// Optional Android WSI path for cores exposing only CPU XRGB8888 frames.
// This samples the completed image. No guest shader data crosses libretro.
#define VK_USE_PLATFORM_ANDROID_KHR
#include "retail_vulkan.hpp"
#include "nvn_resources.h"
#include <android/log.h>
#include <algorithm>
#include <cstring>
#include <vector>

namespace hnr {
namespace {
#define VK_TRY(expr) do { const VkResult r_ = (expr); if (r_ != VK_SUCCESS) { \
    __android_log_print(ANDROID_LOG_WARN, "HNR.WSI", "%s returned %d", #expr, r_); \
    return r_; } } while (0)
constexpr VkFormat rgba = VK_FORMAT_R8G8B8A8_UNORM;
constexpr VkImageSubresourceRange plane{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
struct Target {
    VkImageView view{};
    VkFramebuffer framebuffer{};
    VkSemaphore finished{};
};

class Presenter final : public RetailPresenter {
    VkInstance instance{};
    VkPhysicalDevice gpu{};
    VkDevice device{};
    VkQueue queue{};
    VkSurfaceKHR surface{};
    VkSwapchainKHR chain{};
    VkExtent2D extent{};
    VkBuffer staging{};
    VkDeviceMemory host{}, local{};
    void* mapped{};
    VkImage image{};
    VkImageView texture{};
    VkSampler sampler{};
    VkDescriptorSetLayout layout{};
    VkDescriptorPool descriptors{};
    VkDescriptorSet set{};
    VkRenderPass pass{};
    VkShaderModule vert{}, frag{};
    VkPipelineLayout pipelineLayout{};
    VkPipeline pipeline{};
    VkCommandPool pool{};
    VkCommandBuffer cmd{};
    VkFence fence{};
    VkSemaphore ready{};
    std::vector<Target> targets;

    VkResult allocate(VkMemoryRequirements req, VkMemoryPropertyFlags flags, VkDeviceMemory& memory) {
        VkPhysicalDeviceMemoryProperties types;
        vkGetPhysicalDeviceMemoryProperties(gpu, &types);
        for (uint32_t i = 0; i < types.memoryTypeCount; ++i) {
            if ((req.memoryTypeBits & (1u << i)) && (types.memoryTypes[i].propertyFlags & flags) == flags) {
                VkMemoryAllocateInfo info{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, nullptr, req.size, i};
                return vkAllocateMemory(device, &info, nullptr, &memory);
            }
        }
        return VK_ERROR_FEATURE_NOT_PRESENT;
    }

    VkResult view(VkImage src, VkFormat format, VkImageView& result) {
        VkImageViewCreateInfo info{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO, nullptr, 0,
                                    src, VK_IMAGE_VIEW_TYPE_2D, format, {}, plane};
        return vkCreateImageView(device, &info, nullptr, &result);
    }

    VkResult createSource() {
        VkDeviceSize size = VkDeviceSize(width) * height * 4;
        VkBufferCreateInfo buffer{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, nullptr, 0, size,
            VK_BUFFER_USAGE_TRANSFER_SRC_BIT, VK_SHARING_MODE_EXCLUSIVE, 0, nullptr};
        VK_TRY(vkCreateBuffer(device, &buffer, nullptr, &staging));
        VkMemoryRequirements req;
        vkGetBufferMemoryRequirements(device, staging, &req);
        VK_TRY(allocate(req, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, host));
        VK_TRY(vkBindBufferMemory(device, staging, host, 0));
        VK_TRY(vkMapMemory(device, host, 0, size, 0, &mapped));
        VkImageCreateInfo src{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, nullptr, 0, VK_IMAGE_TYPE_2D,
            rgba, {width,height,1}, 1, 1, VK_SAMPLE_COUNT_1_BIT, VK_IMAGE_TILING_OPTIMAL,
            VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT, VK_SHARING_MODE_EXCLUSIVE,
            0, nullptr, VK_IMAGE_LAYOUT_UNDEFINED};
        VK_TRY(vkCreateImage(device, &src, nullptr, &image));
        vkGetImageMemoryRequirements(device, image, &req);
        VK_TRY(allocate(req, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, local));
        VK_TRY(vkBindImageMemory(device, image, local, 0));
        VK_TRY(view(image, rgba, texture));
        VkSamplerCreateInfo filter{};
        filter.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO;
        filter.minFilter = filter.magFilter = VK_FILTER_LINEAR;
        filter.addressModeU = filter.addressModeV = filter.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        VK_TRY(vkCreateSampler(device, &filter, nullptr, &sampler));

        constexpr auto type = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        // Fragment texture slot 0 follows the vertex range in the host layout.
        HnrSlot slot{0, 0, 1};
        VkDescriptorSetLayoutBinding binding{slot.binding, type, 1, VK_SHADER_STAGE_FRAGMENT_BIT, nullptr};
        VkDescriptorSetLayoutCreateInfo sl{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO, nullptr, 0, 1, &binding};
        VK_TRY(vkCreateDescriptorSetLayout(device, &sl, nullptr, &layout));
        VkDescriptorPoolSize capacity{type, 1};
        VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, nullptr, 0, 1, 1, &capacity};
        VK_TRY(vkCreateDescriptorPool(device, &dp, nullptr, &descriptors));
        VkDescriptorSetAllocateInfo ds{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO, nullptr, descriptors, 1, &layout};
        VK_TRY(vkAllocateDescriptorSets(device, &ds, &set));
        VkDescriptorImageInfo sample{sampler, texture, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
        VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET, nullptr, set, slot.binding,
            0, 1, type, &sample, nullptr, nullptr};
        vkUpdateDescriptorSets(device, 1, &write, 0, nullptr);
        const uint32_t vs[] =
#include "retail.vert.inc"
        ;
        uint32_t fs[] =
#include "retail.frag.inc"
        ;
        if (hnr_link_spirv(fs, sizeof(fs), &slot, 1) != 1) return VK_ERROR_INITIALIZATION_FAILED;
        VkShaderModuleCreateInfo v{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, nullptr, 0, sizeof(vs), vs};
        VkShaderModuleCreateInfo f{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO, nullptr, 0, sizeof(fs), fs};
        VK_TRY(vkCreateShaderModule(device, &v, nullptr, &vert));
        return vkCreateShaderModule(device, &f, nullptr, &frag);
    }

    VkResult buildPipeline(VkFormat format) {
        VkAttachmentDescription attachment{0, format, VK_SAMPLE_COUNT_1_BIT, VK_ATTACHMENT_LOAD_OP_CLEAR,
            VK_ATTACHMENT_STORE_OP_STORE, VK_ATTACHMENT_LOAD_OP_DONT_CARE, VK_ATTACHMENT_STORE_OP_DONT_CARE,
            VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR};
        VkAttachmentReference ref{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
        VkSubpassDescription sub{};
        sub.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
        sub.colorAttachmentCount = 1;
        sub.pColorAttachments = &ref;
        VkSubpassDependency dep{VK_SUBPASS_EXTERNAL, 0, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
            VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, 0, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, 0};
        VkRenderPassCreateInfo rp{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO, nullptr, 0, 1, &attachment, 1, &sub, 1, &dep};
        VK_TRY(vkCreateRenderPass(device, &rp, nullptr, &pass));
        VkPipelineLayoutCreateInfo pl{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO, nullptr, 0, 1, &layout, 0, nullptr};
        VK_TRY(vkCreatePipelineLayout(device, &pl, nullptr, &pipelineLayout));
        VkPipelineShaderStageCreateInfo shaders[] = {
            {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, nullptr, 0, VK_SHADER_STAGE_VERTEX_BIT, vert, "main", nullptr},
            {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, nullptr, 0, VK_SHADER_STAGE_FRAGMENT_BIT, frag, "main", nullptr}};
        VkPipelineVertexInputStateCreateInfo inputs{};
        inputs.sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
        VkPipelineInputAssemblyStateCreateInfo assembly{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO,
            nullptr, 0, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST, VK_FALSE};
        const float scale = std::min(float(extent.width) / width, float(extent.height) / height);
        const float w = scale * width, h = scale * height;
        VkViewport viewport{(extent.width - w)*0.5f, (extent.height - h)*0.5f, w, h, 0, 1};
        VkRect2D scissor{{0,0},extent};
        VkPipelineViewportStateCreateInfo vp{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO, nullptr,
            0, 1, &viewport, 1, &scissor};
        VkPipelineRasterizationStateCreateInfo raster{};
        raster.sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO;
        raster.lineWidth = 1;
        VkPipelineMultisampleStateCreateInfo ms{};
        ms.sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO;
        ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
        VkPipelineColorBlendAttachmentState mask{};
        mask.colorWriteMask = 15;
        VkPipelineColorBlendStateCreateInfo blend{};
        blend.sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO;
        blend.attachmentCount = 1;
        blend.pAttachments = &mask;
        VkGraphicsPipelineCreateInfo pipe{};
        pipe.sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
        pipe.stageCount = 2;
        pipe.pStages = shaders;
        pipe.pVertexInputState = &inputs;
        pipe.pInputAssemblyState = &assembly;
        pipe.pViewportState = &vp;
        pipe.pRasterizationState = &raster;
        pipe.pMultisampleState = &ms;
        pipe.pColorBlendState = &blend;
        pipe.layout = pipelineLayout;
        pipe.renderPass = pass;
        return vkCreateGraphicsPipelines(device, VK_NULL_HANDLE, 1, &pipe, nullptr, &pipeline);
    }

public:
    VkResult init(ANativeWindow* window) {
        const char* extensions[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO, nullptr, "HNR", 1, "HNR", 1, VK_API_VERSION_1_1};
        VkInstanceCreateInfo ci{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, nullptr, 0, &app, 0, nullptr, 2, extensions};
        VK_TRY(vkCreateInstance(&ci, nullptr, &instance));
        VkAndroidSurfaceCreateInfoKHR si{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR, nullptr, 0, window};
        VK_TRY(vkCreateAndroidSurfaceKHR(instance, &si, nullptr, &surface));
        uint32_t count = 0, family = 0;
        VK_TRY(vkEnumeratePhysicalDevices(instance, &count, nullptr));
        std::vector<VkPhysicalDevice> devices(count);
        VK_TRY(vkEnumeratePhysicalDevices(instance, &count, devices.data()));
        for (auto candidate : devices) {
            uint32_t n = 0;
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &n, nullptr);
            std::vector<VkQueueFamilyProperties> props(n);
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &n, props.data());
            for (uint32_t i = 0; i < n; ++i) {
                VkBool32 supported = VK_FALSE;
                VK_TRY(vkGetPhysicalDeviceSurfaceSupportKHR(candidate, i, surface, &supported));
                if (supported && (props[i].queueFlags & VK_QUEUE_GRAPHICS_BIT)) {
                    gpu = candidate; family = i; break;
                }
            }
            if (gpu) break;
        }
        if (!gpu) {
            __android_log_write(ANDROID_LOG_WARN, "HNR.WSI", "No present-capable graphics queue");
            return VK_ERROR_FEATURE_NOT_PRESENT;
        }
        const float priority = 1;
        VkDeviceQueueCreateInfo q{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, nullptr, 0, family, 1, &priority};
        const char* swap = VK_KHR_SWAPCHAIN_EXTENSION_NAME;
        VkDeviceCreateInfo dc{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, nullptr, 0, 1, &q, 0, nullptr, 1, &swap, nullptr};
        VK_TRY(vkCreateDevice(gpu, &dc, nullptr, &device));
        vkGetDeviceQueue(device, family, 0, &queue);

        VkSurfaceCapabilitiesKHR caps;
        VK_TRY(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu, surface, &caps));
        if (!(caps.supportedUsageFlags & VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT)) return VK_ERROR_FORMAT_NOT_SUPPORTED;
        extent = caps.currentExtent;
        if (extent.width == UINT32_MAX) {
            extent.width = std::clamp(uint32_t(ANativeWindow_getWidth(window)), caps.minImageExtent.width, caps.maxImageExtent.width);
            extent.height = std::clamp(uint32_t(ANativeWindow_getHeight(window)), caps.minImageExtent.height, caps.maxImageExtent.height);
        }
        if (!extent.width || !extent.height) return VK_ERROR_OUT_OF_DATE_KHR;
        VK_TRY(vkGetPhysicalDeviceSurfaceFormatsKHR(gpu, surface, &count, nullptr));
        std::vector<VkSurfaceFormatKHR> formats(count);
        VK_TRY(vkGetPhysicalDeviceSurfaceFormatsKHR(gpu, surface, &count, formats.data()));
        VkFormat format = VK_FORMAT_UNDEFINED;
        for (auto f : formats) {
            if (f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR &&
                (f.format == rgba || f.format == VK_FORMAT_B8G8R8A8_UNORM)) format = f.format;
            if (format == rgba) break;
        }
        if (format == VK_FORMAT_UNDEFINED) return VK_ERROR_FORMAT_NOT_SUPPORTED;
        auto alpha = static_cast<VkCompositeAlphaFlagBitsKHR>(caps.supportedCompositeAlpha & -caps.supportedCompositeAlpha);
        auto transform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
                         ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR : caps.currentTransform;
        uint32_t num = caps.minImageCount + 1;
        if (caps.maxImageCount) num = std::min(num, caps.maxImageCount);
        VkSwapchainCreateInfoKHR chainInfo{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR, nullptr, 0, surface,
            num, format, VK_COLOR_SPACE_SRGB_NONLINEAR_KHR, extent, 1, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT,
            VK_SHARING_MODE_EXCLUSIVE, 0, nullptr, transform, alpha, VK_PRESENT_MODE_FIFO_KHR, VK_TRUE, VK_NULL_HANDLE};
        VK_TRY(vkCreateSwapchainKHR(device, &chainInfo, nullptr, &chain));
        VK_TRY(createSource());
        VK_TRY(buildPipeline(format));
        VK_TRY(vkGetSwapchainImagesKHR(device, chain, &count, nullptr));
        std::vector<VkImage> images(count);
        VK_TRY(vkGetSwapchainImagesKHR(device, chain, &count, images.data()));
        targets.resize(count);
        VkSemaphoreCreateInfo sem{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO, nullptr, 0};
        for (uint32_t i = 0; i < count; ++i) {
            auto& t = targets[i];
            VK_TRY(view(images[i], format, t.view));
            VkFramebufferCreateInfo fb{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO, nullptr, 0,
                pass, 1, &t.view, extent.width, extent.height, 1};
            VK_TRY(vkCreateFramebuffer(device, &fb, nullptr, &t.framebuffer));
            VK_TRY(vkCreateSemaphore(device, &sem, nullptr, &t.finished));
        }
        VK_TRY(vkCreateSemaphore(device, &sem, nullptr, &ready));
        VkCommandPoolCreateInfo pc{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, nullptr, 0, family};
        VK_TRY(vkCreateCommandPool(device, &pc, nullptr, &pool));
        VkCommandBufferAllocateInfo alloc{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, nullptr,
            pool, VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1};
        VK_TRY(vkAllocateCommandBuffers(device, &alloc, &cmd));
        VkFenceCreateInfo fc{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO, nullptr, VK_FENCE_CREATE_SIGNALED_BIT};
        return vkCreateFence(device, &fc, nullptr, &fence);
    }

    VkResult present(const uint8_t* frame, size_t pitch) override {
        // Host staging and the source texture are reused after this fence. A
        // present semaphore belongs to its image, not to the staging buffer.
        constexpr uint64_t timeout = 1000000000;
        VK_TRY(vkWaitForFences(device, 1, &fence, VK_TRUE, timeout));
        uint32_t index;
        auto acquired = vkAcquireNextImageKHR(device, chain, timeout, ready, VK_NULL_HANDLE, &index);
        if (acquired != VK_SUCCESS && acquired != VK_SUBOPTIMAL_KHR) return acquired;
        auto& target = targets[index];
        for (uint32_t y = 0; y < height; ++y)
            std::memcpy(static_cast<uint8_t*>(mapped) + y * width * 4, frame + y * pitch, width * 4);
        VK_TRY(vkResetCommandPool(device, pool, 0));
        VkCommandBufferBeginInfo start{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, nullptr,
            VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT, nullptr};
        VK_TRY(vkBeginCommandBuffer(cmd, &start));
        VkImageMemoryBarrier bar{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, nullptr, 0, VK_ACCESS_TRANSFER_WRITE_BIT,
            VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_QUEUE_FAMILY_IGNORED,
            VK_QUEUE_FAMILY_IGNORED, image, plane};
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
            0, 0, nullptr, 0, nullptr, 1, &bar);
        VkBufferImageCopy copy{0,0,0,{VK_IMAGE_ASPECT_COLOR_BIT,0,0,1},{0,0,0},{width,height,1}};
        vkCmdCopyBufferToImage(cmd, staging, image, bar.newLayout, 1, &copy);
        bar.srcAccessMask = bar.dstAccessMask;
        bar.dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
        bar.oldLayout = bar.newLayout;
        bar.newLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
            0, 0, nullptr, 0, nullptr, 1, &bar);
        VkClearValue clear{};
        clear.color.float32[3] = 1;
        VkRenderPassBeginInfo begin{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO, nullptr, pass,
            target.framebuffer, {{0,0},extent}, 1, &clear};
        vkCmdBeginRenderPass(cmd, &begin, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout, 0, 1, &set, 0, nullptr);
        vkCmdDraw(cmd, 3, 1, 0, 0);
        vkCmdEndRenderPass(cmd);
        VK_TRY(vkEndCommandBuffer(cmd));
        VkPipelineStageFlags wait = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO, nullptr, 1, &ready, &wait, 1, &cmd, 1, &target.finished};
        VK_TRY(vkResetFences(device, 1, &fence));
        VK_TRY(vkQueueSubmit(queue, 1, &submit, fence));
        VkPresentInfoKHR presentInfo{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR, nullptr, 1, &target.finished,
            1, &chain, &index, nullptr};
        auto result = vkQueuePresentKHR(queue, &presentInfo);
        return result == VK_SUBOPTIMAL_KHR ? VK_SUCCESS : result;
    }

    ~Presenter() override {
        if (device) {
            vkDeviceWaitIdle(device);
            vkDestroyCommandPool(device, pool, nullptr);
            vkDestroyFence(device, fence, nullptr);
            vkDestroySemaphore(device, ready, nullptr);
            for (const auto& t : targets) {
                vkDestroySemaphore(device, t.finished, nullptr);
                vkDestroyFramebuffer(device, t.framebuffer, nullptr);
                vkDestroyImageView(device, t.view, nullptr);
            }
            vkDestroyPipeline(device, pipeline, nullptr);
            vkDestroyPipelineLayout(device, pipelineLayout, nullptr);
            vkDestroyShaderModule(device, vert, nullptr);
            vkDestroyShaderModule(device, frag, nullptr);
            vkDestroyRenderPass(device, pass, nullptr);
            vkDestroyDescriptorPool(device, descriptors, nullptr);
            vkDestroyDescriptorSetLayout(device, layout, nullptr);
            vkDestroySampler(device, sampler, nullptr);
            vkDestroyImageView(device, texture, nullptr);
            vkDestroyImage(device, image, nullptr);
            vkFreeMemory(device, local, nullptr);
            if (mapped) vkUnmapMemory(device, host);
            vkDestroyBuffer(device, staging, nullptr);
            vkFreeMemory(device, host, nullptr);
            vkDestroySwapchainKHR(device, chain, nullptr);
            vkDestroyDevice(device, nullptr);
        }
        if (surface) vkDestroySurfaceKHR(instance, surface, nullptr);
        if (instance) vkDestroyInstance(instance, nullptr);
    }
};
#undef VK_TRY
}

std::unique_ptr<RetailPresenter> open_presenter(ANativeWindow* window, uint32_t w, uint32_t h, VkResult& error) {
    auto presenter = std::make_unique<Presenter>();
    presenter->width = w;
    presenter->height = h;
    error = presenter->init(window);
    if (error != VK_SUCCESS) return {};
    return presenter;
}
}
