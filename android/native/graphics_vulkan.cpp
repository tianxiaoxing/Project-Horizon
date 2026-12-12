// SPDX-License-Identifier: MIT
#include "graphics.hpp"
#include <vulkan/vulkan.h>
#include <vector>
#include <cstring>
#include "menu_session.hpp"

namespace hnr {
namespace {

VkClearValue color(uint32_t argb) {
    VkClearValue value{};
    value.color.float32[0] = float((argb >> 16) & 255) / 255.0f;
    value.color.float32[1] = float((argb >> 8) & 255) / 255.0f;
    value.color.float32[2] = float(argb & 255) / 255.0f;
    value.color.float32[3] = float(argb >> 24) / 255.0f;
    return value;
}

class VulkanEngine final : public SurfaceDecoder {
public:
    explicit VulkanEngine(VkFormat requested) : format(requested) {}
    ~VulkanEngine() override {
        if (device) {
            if (submitted) vkDeviceWaitIdle(device);
            if (fence) vkDestroyFence(device, fence, nullptr);
            if (pool) vkDestroyCommandPool(device, pool, nullptr);
            if (mapped_surface) vkUnmapMemory(device, buffer_memory);
            if (pipeline) vkDestroyPipeline(device, pipeline, nullptr);
            if (pipeline_layout) vkDestroyPipelineLayout(device, pipeline_layout, nullptr);
            if (descriptors) vkDestroyDescriptorPool(device, descriptors, nullptr);
            if (set_layout) vkDestroyDescriptorSetLayout(device, set_layout, nullptr);
            if (framebuffer) vkDestroyFramebuffer(device, framebuffer, nullptr);
            if (pass) vkDestroyRenderPass(device, pass, nullptr);
            if (view) vkDestroyImageView(device, view, nullptr);
            if (image) vkDestroyImage(device, image, nullptr);
            if (image_memory) vkFreeMemory(device, image_memory, nullptr);
            if (buffer) vkDestroyBuffer(device, buffer, nullptr);
            if (buffer_memory) vkFreeMemory(device, buffer_memory, nullptr);
            vkDestroyDevice(device, nullptr);
        }
        if (instance) vkDestroyInstance(instance, nullptr);
    }

    bool run(const GraphicsFrame& frame, std::vector<uint32_t>& result) {
        if (!open_device() || !create_image(frame) || !create_readback(frame) || !create_pass(frame) ||
            !record_and_submit(frame)) return false;
        return read(frame, result);
    }

    const uint8_t* decode(const uint8_t* tiled) override {
        if (!mapped_surface) return nullptr;
        std::memcpy(mapped_surface, tiled, MenuSession::tiled_size);
        if (!submit()) return nullptr;
        return static_cast<const uint8_t*>(mapped_surface) + MenuSession::tiled_size;
    }

#if defined(HNR_ENABLE_COMPAT_CPU)
    // Allocate and record once per application session. The guest never has
    // access to the mapped buffer or to any device handles.
    bool prepare_surface() {
        static_assert(MenuSession::tiled_size == 320 * 768 * 16 && MenuSession::height == 720);
        if (!open_device()) return false;
        VkBufferCreateInfo info{};
        info.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        info.size = MenuSession::tiled_size + MenuSession::height * MenuSession::pitch;
        info.usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
        if (vkCreateBuffer(device, &info, nullptr, &buffer) != VK_SUCCESS) return false;
        VkMemoryRequirements req{};
        vkGetBufferMemoryRequirements(device, buffer, &req);
        if (!allocate(req, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                      VK_MEMORY_PROPERTY_HOST_CACHED_BIT, buffer_memory) ||
            vkBindBufferMemory(device, buffer, buffer_memory, 0) != VK_SUCCESS ||
            vkMapMemory(device, buffer_memory, 0, info.size, 0, &mapped_surface) != VK_SUCCESS) return false;

        VkDescriptorSetLayoutBinding binding{0, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
        VkDescriptorSetLayoutCreateInfo layout{};
        layout.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
        layout.bindingCount = 1;
        layout.pBindings = &binding;
        if (vkCreateDescriptorSetLayout(device, &layout, nullptr, &set_layout) != VK_SUCCESS) return false;
        VkDescriptorPoolSize pool_size{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1};
        VkDescriptorPoolCreateInfo descriptor_info{};
        descriptor_info.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
        descriptor_info.maxSets = descriptor_info.poolSizeCount = 1;
        descriptor_info.pPoolSizes = &pool_size;
        if (vkCreateDescriptorPool(device, &descriptor_info, nullptr, &descriptors) != VK_SUCCESS) return false;
        VkDescriptorSetAllocateInfo allocation{};
        allocation.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
        allocation.descriptorPool = descriptors;
        allocation.descriptorSetCount = 1;
        allocation.pSetLayouts = &set_layout;
        VkDescriptorSet set{};
        if (vkAllocateDescriptorSets(device, &allocation, &set) != VK_SUCCESS) return false;
        VkDescriptorBufferInfo range{buffer, 0, info.size};
        VkWriteDescriptorSet write{};
        write.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
        write.dstSet = set;
        write.descriptorCount = 1;
        write.descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
        write.pBufferInfo = &range;
        vkUpdateDescriptorSets(device, 1, &write, 0, nullptr);

        VkPipelineLayoutCreateInfo pl{};
        pl.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
        pl.setLayoutCount = 1;
        pl.pSetLayouts = &set_layout;
        if (vkCreatePipelineLayout(device, &pl, nullptr, &pipeline_layout) != VK_SUCCESS) return false;
        static constexpr uint32_t shader[] =
#include "surface.inc"
        ;
        VkShaderModuleCreateInfo module{};
        module.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
        module.codeSize = sizeof(shader);
        module.pCode = shader;
        VkComputePipelineCreateInfo ci{};
        ci.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
        ci.layout = pipeline_layout;
        ci.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
        ci.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
        ci.stage.pName = "main";
        if (vkCreateShaderModule(device, &module, nullptr, &ci.stage.module) != VK_SUCCESS) return false;
        const auto rc = vkCreateComputePipelines(device, VK_NULL_HANDLE, 1, &ci, nullptr, &pipeline);
        vkDestroyShaderModule(device, ci.stage.module, nullptr);
        if (rc != VK_SUCCESS || !begin_commands()) return false;
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline_layout, 0, 1, &set, 0, nullptr);
        vkCmdDispatch(cmd, MenuSession::width / 64, MenuSession::height / 8, 1);
        return end_commands(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT);
    }
#endif

private:
    const VkFormat format;
    VkInstance instance{};
    VkPhysicalDevice physical{};
    VkDevice device{};
    VkQueue queue{};
    uint32_t family = 0;
    VkImage image{};
    VkDeviceMemory image_memory{};
    VkImageView view{};
    VkRenderPass pass{};
    VkFramebuffer framebuffer{};
    VkBuffer buffer{};
    VkDeviceMemory buffer_memory{};
    VkCommandPool pool{};
    VkFence fence{};
    VkCommandBuffer cmd{};
    VkPipeline pipeline{};
    VkPipelineLayout pipeline_layout{};
    VkDescriptorPool descriptors{};
    VkDescriptorSetLayout set_layout{};
    void* mapped_surface = nullptr;
    bool coherent = false;
    bool submitted = false;

    bool open_device() {
        VkApplicationInfo app{};
        app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
        app.pApplicationName = "Horizon Native Runtime";
        app.apiVersion = format == VK_FORMAT_B8G8R8A8_UNORM ? VK_API_VERSION_1_1 : VK_API_VERSION_1_0;
        VkInstanceCreateInfo ic{};
        ic.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
        ic.pApplicationInfo = &app;
        if (vkCreateInstance(&ic, nullptr, &instance) != VK_SUCCESS) return false;

        uint32_t count = 0;
        if (vkEnumeratePhysicalDevices(instance, &count, nullptr) != VK_SUCCESS || count == 0) return false;
        std::vector<VkPhysicalDevice> devices(count);
        if (vkEnumeratePhysicalDevices(instance, &count, devices.data()) != VK_SUCCESS) return false;
        if (!count) return false;
        // The retail core uses GPU 0 for its BGRA8 readback.
        if (format == VK_FORMAT_B8G8R8A8_UNORM) devices.resize(1);
        for (const auto candidate : devices) {
            const bool compute = format == VK_FORMAT_UNDEFINED;
            if (!compute) {
                VkFormatProperties props{};
                vkGetPhysicalDeviceFormatProperties(candidate, format, &props);
                if ((props.optimalTilingFeatures & VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT) == 0) continue;
            }
            uint32_t queues = 0;
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &queues, nullptr);
            std::vector<VkQueueFamilyProperties> entries(queues);
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &queues, entries.data());
            for (uint32_t i = 0; i < queues; ++i) {
                if ((entries[i].queueFlags & (compute ? VK_QUEUE_COMPUTE_BIT : VK_QUEUE_GRAPHICS_BIT)) && entries[i].queueCount != 0) {
                    physical = candidate;
                    family = i;
                    break;
                }
            }
            if (physical) break;
        }
        if (!physical) return false;
        const float priority = 1.0f;
        VkDeviceQueueCreateInfo q{};
        q.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
        q.queueFamilyIndex = family;
        q.queueCount = 1;
        q.pQueuePriorities = &priority;
        VkDeviceCreateInfo dc{};
        dc.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
        dc.queueCreateInfoCount = 1;
        dc.pQueueCreateInfos = &q;
        if (vkCreateDevice(physical, &dc, nullptr, &device) != VK_SUCCESS) return false;
        vkGetDeviceQueue(device, family, 0, &queue);
        return queue != VK_NULL_HANDLE;
    }

    bool allocate(const VkMemoryRequirements& req, VkMemoryPropertyFlags required,
                  VkMemoryPropertyFlags preferred, VkDeviceMemory& out, bool* is_coherent = nullptr) {
        VkPhysicalDeviceMemoryProperties props{};
        vkGetPhysicalDeviceMemoryProperties(physical, &props);
        uint32_t selected = props.memoryTypeCount;
        for (uint32_t i = 0; i < props.memoryTypeCount; ++i) {
            const auto flags = props.memoryTypes[i].propertyFlags;
            if ((req.memoryTypeBits & (1u << i)) == 0 || (flags & required) != required) continue;
            if (selected == props.memoryTypeCount) selected = i;
            if ((flags & preferred) == preferred) {
                selected = i;
                break;
            }
        }
        if (selected == props.memoryTypeCount) return false;
        if (is_coherent) {
            *is_coherent = (props.memoryTypes[selected].propertyFlags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) != 0;
        }
        VkMemoryAllocateInfo alloc{};
        alloc.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        alloc.allocationSize = req.size;
        alloc.memoryTypeIndex = selected;
        return vkAllocateMemory(device, &alloc, nullptr, &out) == VK_SUCCESS;
    }

    bool create_image(const GraphicsFrame& frame) {
        VkImageCreateInfo info{};
        info.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
        info.imageType = VK_IMAGE_TYPE_2D;
        info.format = format;
        info.extent = {frame.width, frame.height, 1};
        info.mipLevels = 1;
        info.arrayLayers = 1;
        info.samples = VK_SAMPLE_COUNT_1_BIT;
        info.tiling = VK_IMAGE_TILING_OPTIMAL;
        info.usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
        info.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        info.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        if (vkCreateImage(device, &info, nullptr, &image) != VK_SUCCESS) return false;
        VkMemoryRequirements req{};
        vkGetImageMemoryRequirements(device, image, &req);
        if (!allocate(req, 0, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, image_memory) ||
            vkBindImageMemory(device, image, image_memory, 0) != VK_SUCCESS) return false;

        VkImageViewCreateInfo v{};
        v.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
        v.image = image;
        v.viewType = VK_IMAGE_VIEW_TYPE_2D;
        v.format = format;
        v.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        return vkCreateImageView(device, &v, nullptr, &view) == VK_SUCCESS;
    }

    bool create_readback(const GraphicsFrame& frame) {
        VkBufferCreateInfo info{};
        info.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        info.size = VkDeviceSize(frame.width) * frame.height * 4;
        info.usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT;
        info.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        if (vkCreateBuffer(device, &info, nullptr, &buffer) != VK_SUCCESS) return false;
        VkMemoryRequirements req{};
        vkGetBufferMemoryRequirements(device, buffer, &req);
        return allocate(req, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT, VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                        buffer_memory, &coherent) &&
               vkBindBufferMemory(device, buffer, buffer_memory, 0) == VK_SUCCESS;
    }

    bool create_pass(const GraphicsFrame& frame) {
        VkAttachmentDescription attachment{};
        attachment.format = format;
        attachment.samples = VK_SAMPLE_COUNT_1_BIT;
        attachment.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
        attachment.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
        attachment.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
        attachment.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
        attachment.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        attachment.finalLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
        VkAttachmentReference ref{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
        VkSubpassDescription sub{};
        sub.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
        sub.colorAttachmentCount = 1;
        sub.pColorAttachments = &ref;
        VkSubpassDependency dependency{};
        dependency.srcSubpass = 0;
        dependency.dstSubpass = VK_SUBPASS_EXTERNAL;
        dependency.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
        dependency.dstStageMask = VK_PIPELINE_STAGE_TRANSFER_BIT;
        dependency.srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
        dependency.dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT;
        VkRenderPassCreateInfo rp{};
        rp.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO;
        rp.attachmentCount = 1;
        rp.pAttachments = &attachment;
        rp.subpassCount = 1;
        rp.pSubpasses = &sub;
        rp.dependencyCount = 1;
        rp.pDependencies = &dependency;
        if (vkCreateRenderPass(device, &rp, nullptr, &pass) != VK_SUCCESS) return false;

        VkFramebufferCreateInfo fb{};
        fb.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO;
        fb.renderPass = pass;
        fb.attachmentCount = 1;
        fb.pAttachments = &view;
        fb.width = frame.width;
        fb.height = frame.height;
        fb.layers = 1;
        return vkCreateFramebuffer(device, &fb, nullptr, &framebuffer) == VK_SUCCESS;
    }

    bool begin_commands() {
        VkCommandPoolCreateInfo pi{};
        pi.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
        pi.queueFamilyIndex = family;
        if (vkCreateCommandPool(device, &pi, nullptr, &pool) != VK_SUCCESS) return false;
        VkCommandBufferAllocateInfo ai{};
        ai.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
        ai.commandPool = pool;
        ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        ai.commandBufferCount = 1;
        if (vkAllocateCommandBuffers(device, &ai, &cmd) != VK_SUCCESS) return false;
        VkCommandBufferBeginInfo bi{};
        bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
        return vkBeginCommandBuffer(cmd, &bi) == VK_SUCCESS;
    }

    bool record_and_submit(const GraphicsFrame& frame) {
        if (!begin_commands()) return false;
        const auto clear = color(frame.background);
        VkRenderPassBeginInfo pass_begin{};
        pass_begin.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO;
        pass_begin.renderPass = pass;
        pass_begin.framebuffer = framebuffer;
        pass_begin.renderArea.extent = {frame.width, frame.height};
        pass_begin.clearValueCount = 1;
        pass_begin.pClearValues = &clear;
        vkCmdBeginRenderPass(cmd, &pass_begin, VK_SUBPASS_CONTENTS_INLINE);
        for (const auto& sample : frame.rectangles) {
            VkClearAttachment attachment{VK_IMAGE_ASPECT_COLOR_BIT, 0, color(sample.argb)};
            VkClearRect rect{{{static_cast<int32_t>(sample.x), static_cast<int32_t>(sample.y)},
                              {sample.width, sample.height}}, 0, 1};
            vkCmdClearAttachments(cmd, 1, &attachment, 1, &rect);
        }
        vkCmdEndRenderPass(cmd);

        VkBufferImageCopy region{};
        region.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.imageExtent = {frame.width, frame.height, 1};
        vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer, 1, &region);
        return end_commands(VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT) && submit();
    }

    bool end_commands(VkPipelineStageFlags stage, VkAccessFlags writes) {
        VkBufferMemoryBarrier barrier{};
        barrier.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER;
        barrier.srcAccessMask = writes;
        barrier.dstAccessMask = VK_ACCESS_HOST_READ_BIT;
        barrier.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        barrier.buffer = buffer;
        barrier.size = VK_WHOLE_SIZE;
        vkCmdPipelineBarrier(cmd, stage, VK_PIPELINE_STAGE_HOST_BIT,
                             0, 0, nullptr, 1, &barrier, 0, nullptr);
        if (vkEndCommandBuffer(cmd) != VK_SUCCESS) return false;
        VkFenceCreateInfo fi{};
        fi.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
        return vkCreateFence(device, &fi, nullptr, &fence) == VK_SUCCESS;
    }

    bool submit() {
        if (vkResetFences(device, 1, &fence) != VK_SUCCESS) return false;
        VkSubmitInfo si{};
        si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
        si.commandBufferCount = 1;
        si.pCommandBuffers = &cmd;
        if (vkQueueSubmit(queue, 1, &si, fence) != VK_SUCCESS) return false;
        submitted = true;
        if (vkWaitForFences(device, 1, &fence, VK_TRUE, UINT64_MAX) != VK_SUCCESS) return false;
        submitted = false;
        return true;
    }

    bool read(const GraphicsFrame& frame, std::vector<uint32_t>& result) {
        const size_t pixels = size_t(frame.width) * frame.height;
        result.resize(pixels);
        void* mapped = nullptr;
        if (vkMapMemory(device, buffer_memory, 0, VK_WHOLE_SIZE, 0, &mapped) != VK_SUCCESS) return false;
        if (!coherent) {
            VkMappedMemoryRange range{};
            range.sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE;
            range.memory = buffer_memory;
            range.size = VK_WHOLE_SIZE;
            if (vkInvalidateMappedMemoryRanges(device, 1, &range) != VK_SUCCESS) {
                vkUnmapMemory(device, buffer_memory);
                return false;
            }
        }
        const auto* bytes = static_cast<const uint8_t*>(mapped);
        const unsigned red = format == VK_FORMAT_B8G8R8A8_UNORM ? 2 : 0;
        for (size_t i = 0; i < pixels; ++i, bytes += 4) {
            result[i] = (uint32_t(bytes[3]) << 24) | (uint32_t(bytes[red]) << 16) |
                        (uint32_t(bytes[1]) << 8) | uint32_t(bytes[2 - red]);
        }
        vkUnmapMemory(device, buffer_memory);
        return true;
    }
};
}

#if defined(HNR_ENABLE_COMPAT_CPU)
std::unique_ptr<SurfaceDecoder> make_surface_decoder() {
    auto decoder = std::make_unique<VulkanEngine>(VK_FORMAT_UNDEFINED);
    if (!decoder->prepare_surface()) return nullptr;
    return decoder;
}
#endif

bool render_vulkan(const GraphicsFrame& frame, std::vector<uint32_t>& argb, bool headless_bgra) {
    VulkanEngine draw(headless_bgra ? VK_FORMAT_B8G8R8A8_UNORM : VK_FORMAT_R8G8B8A8_UNORM);
    return draw.run(frame, argb);
}
}
