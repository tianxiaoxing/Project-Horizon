// SPDX-License-Identifier: MIT
// Android frontend for the bundled suyu v14.1.0 libretro core.
// The activity owns one session per dedicated process. All core entry points
// run on its worker thread. UI calls only update the pad and cancellation flag.
#include <android/native_window_jni.h>
#include <android/log.h>
#if defined(__aarch64__)
#include <arm_neon.h>
#endif
#include <dlfcn.h>
#include <string>
#include <unistd.h>
#include <jni.h>
#include <vulkan/vulkan.h>
#include "libretro.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

namespace {
using Clock = std::chrono::steady_clock;
std::atomic<bool> stop{false};
std::atomic_flag started = ATOMIC_FLAG_INIT;

struct Pad {
    uint16_t buttons = 0;
    int16_t sticks[2][2]{};
};
std::mutex input_mutex;
Pad pending, polled;
uint16_t pressed = 0;

void poll() {
    std::lock_guard<std::mutex> lock(input_mutex);
    polled = pending;
    // Preserve a press and release that both arrived between two frames.
    polled.buttons |= pressed;
    pressed = 0;
}

int16_t input(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port != 0) return 0;
    if (device == RETRO_DEVICE_JOYPAD && index == 0) {
        if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return static_cast<int16_t>(polled.buttons);
        if (id < 16) return (polled.buttons >> id) & 1;
    }
    if (device == RETRO_DEVICE_ANALOG && index < 2 && id < 2) return polled.sticks[index][id];
    return 0;
}

struct Session {
    ANativeWindow* window;
    const char* system;
    const char* saves;
    int view_width, view_height;
    int buffer_width = 0, buffer_height = 0;
    bool accepted_format = false;
    bool visible = false;
    bool shutdown = false;
    const char* error = nullptr;
    uint64_t presented = 0;
};

// With host audio and Vulkan readback the environment, input and video
// callbacks are synchronous calls made from the libretro frontend thread.
thread_local Session* session = nullptr;

const char* option(const char* key) {
    if (!key) return nullptr;
    if (!std::strcmp(key, "suyu_use_docked")) return "No";
    if (!std::strcmp(key, "suyu_resolution")) return "1x";
    if (!std::strcmp(key, "suyu_cpu_accuracy")) return "Auto";
    if (!std::strcmp(key, "suyu_scaling_filter")) return "Bilinear";
    if (!std::strcmp(key, "suyu_anti_aliasing")) return "None";
    if (!std::strcmp(key, "suyu_online_enable")) return "Disabled";
    if (!std::strcmp(key, "suyu_show_perf")) return "Off";
    // The Android build ships Oboe and drives its audio device directly.
    if (!std::strcmp(key, "suyu_audio_output")) return "Host (direct)";
    return nullptr;
}

bool environment(unsigned command, void* data) {
    if (!session) return false;
    if (command == RETRO_ENVIRONMENT_SHUTDOWN) {
        session->shutdown = true;
        return true;
    }
    if (!data) return false;
    switch (command) {
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        *static_cast<const char**>(data) = session->system;
        return true;
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
        *static_cast<const char**>(data) = session->saves;
        return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
        session->accepted_format = *static_cast<retro_pixel_format*>(data) == RETRO_PIXEL_FORMAT_XRGB8888;
        return session->accepted_format;
    case RETRO_ENVIRONMENT_GET_CAN_DUPE:
        *static_cast<bool*>(data) = true;
        return true;
    case RETRO_ENVIRONMENT_GET_VARIABLE: {
        auto& var = *static_cast<retro_variable*>(data);
        var.value = option(var.key);
        return var.value != nullptr;
    }
    case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
        *static_cast<bool*>(data) = false;
        return true;
    default:
        // The bundled Android core owns the Vulkan device. It sends the
        // composed pixels to video() and does not need a frontend context.
        return false;
    }
}

inline uint32_t rgba(uint32_t pixel) {
    return 0xff000000u | ((pixel & 0xffu) << 16) | (pixel & 0xff00u) | ((pixel >> 16) & 0xffu);
}

// Surface consumers can pin their buffer size or resize during a frame.
// Fit the Vulkan readback into the actual buffer, preserving the content
// aspect ratio. Keep the common unscaled path vectorized.
bool draw(const uint8_t* source, int width, int height, size_t pitch,
          const ANativeWindow_Buffer& target, bool& has_content) {
    if (!target.bits || target.width <= 0 || target.height <= 0 || target.stride < target.width ||
        (target.format != WINDOW_FORMAT_RGBA_8888 && target.format != WINDOW_FORMAT_RGBX_8888)) return false;
    int out_w = target.width, out_h = target.height;
    if (int64_t(out_w) * height > int64_t(out_h) * width)
        out_w = std::max(1, int((int64_t(out_h) * width + height / 2) / height));
    else
        out_h = std::max(1, int((int64_t(out_w) * height + width / 2) / width));
    const int left = (target.width - out_w) / 2, top = (target.height - out_h) / 2;
    auto* line = static_cast<uint32_t*>(target.bits);
    uint32_t first = 0;
    if (!has_content) std::memcpy(&first, source, sizeof(first));
    for (int y = 0; y < target.height; ++y, line += target.stride) {
        if (y < top || y >= top + out_h) {
            std::fill_n(line, target.width, 0xff000000u);
            continue;
        }
        std::fill_n(line, left, 0xff000000u);
        std::fill(line + left + out_w, line + target.width, 0xff000000u);
        const auto* row = source + (int64_t(y - top) * height / out_h) * pitch;
        int x = 0;
        // Once a non-uniform row has been seen, the remaining rows and
        // subsequent frames only need the BGRA to opaque RGBA conversion.
#if defined(__aarch64__)
        if (has_content && out_w == width) {
            for (; x + 16 <= width; x += 16) {
                const auto bgra = vld4q_u8(row + x * 4);
                const uint8x16x4_t rgba = {{bgra.val[2], bgra.val[1], bgra.val[0], vdupq_n_u8(255)}};
                vst4q_u8(reinterpret_cast<uint8_t*>(line + left + x), rgba);
            }
        }
#endif
        uint32_t variation = 0;
        for (; x < out_w; ++x) {
            const int src_x = out_w == width ? x : int(int64_t(x) * width / out_w);
            uint32_t pixel;
            std::memcpy(&pixel, row + 4 * src_x, 4);
            if (!has_content) variation |= pixel ^ first;
            // Native little-endian XRGB8888 is B,G,R,X in memory.
            line[left + x] = rgba(pixel);
        }
        // Exclude the placeholder black frame, clears and alpha-only changes.
        has_content |= (variation & 0x00ffffffu) != 0;
    }
    return true;
}

void video(const void* frame, unsigned width, unsigned height, size_t pitch) {
    if (!session || !frame || stop.load() || session->error) return; // nullptr repeats the last frame
    auto& s = *session;
    if (!s.accepted_format || frame == RETRO_HW_FRAME_BUFFER_VALID || !width || !height ||
        width > 5120 || height > 2880 || pitch < 4u * width || pitch > 65536) {
        s.error = "核心返回了不支持的画面格式";
        return;
    }

    // Let SurfaceFlinger scale the posted buffer. Preserve the content aspect
    // even if the host surface is wider or taller than the guest.
    const int w = std::max<int>(width, (int64_t(height) * s.view_width + s.view_height / 2) / s.view_height);
    const int h = std::max<int>(height, (int64_t(width) * s.view_height + s.view_width / 2) / s.view_width);
    if (w != s.buffer_width || h != s.buffer_height) {
        if (w > 8192 || h > 8192 || int64_t(w) * h > 16 * 1024 * 1024 ||
            ANativeWindow_setBuffersGeometry(s.window, w, h, WINDOW_FORMAT_RGBA_8888) != 0) {
            __android_log_write(ANDROID_LOG_WARN, "HNR.Retail", "Surface geometry fixed, fitting readback");
        }
        s.buffer_width = w;
        s.buffer_height = h;
    }
    ANativeWindow_Buffer buffer{};
    if (ANativeWindow_lock(s.window, &buffer, nullptr) != 0) {
        s.error = "游戏显示窗口已失效";
        return;
    }
    bool has_content = s.visible;
    const bool ok = draw(static_cast<const uint8_t*>(frame), width, height, pitch, buffer, has_content);
    if (ANativeWindow_unlockAndPost(s.window) != 0 || !ok) s.error = "游戏画面提交失败";
    else if (has_content) {
        s.visible = true;
        ++s.presented;
    }
}

class UtfPath {
    JNIEnv* env;
    jstring text;
public:
    const char* bytes;
    UtfPath(JNIEnv* e, jstring path) : env(e), text(path),
        bytes(path && !e->ExceptionCheck() ? e->GetStringUTFChars(path, nullptr) : nullptr) {}
    ~UtfPath() { if (bytes) env->ReleaseStringUTFChars(text, bytes); }
};

// Match the packaged headless renderer. It requests the loader's available
// API, requires at least 1.1 and uses GPU 0. Its extension checks are advisory.
struct DriverCheck {
    const char* blocker = nullptr;
    const char* warning = nullptr;
};

DriverCheck check_capabilities(uint32_t api, const VkExtensionProperties* extensions, size_t count) {
    if (api < VK_API_VERSION_1_1) return {"游戏核心需要 Vulkan 1.1 或更高版本"};
    constexpr const char* optional[] = {
        "VK_EXT_vertex_attribute_divisor", "VK_KHR_driver_properties",
        "VK_KHR_sampler_mirror_clamp_to_edge", "VK_KHR_shader_float_controls"
    };
    for (const char* name : optional) {
        // The three KHR extensions here were promoted to Vulkan 1.2.
        if (api >= VK_API_VERSION_1_2 && std::strncmp(name, "VK_KHR_", 7) == 0) continue;
        size_t i = 0;
        while (i < count && std::strcmp(name, extensions[i].extensionName) != 0) ++i;
        if (i == count) return {nullptr, name};
    }
    return {};
}

DriverCheck check_driver(VkPhysicalDevice device) {
    VkPhysicalDeviceProperties properties{};
    vkGetPhysicalDeviceProperties(device, &properties);
    __android_log_print(ANDROID_LOG_INFO, "HNR.Retail", "GPU0 %s Vulkan %u.%u driver %u",
        properties.deviceName, VK_VERSION_MAJOR(properties.apiVersion),
        VK_VERSION_MINOR(properties.apiVersion), properties.driverVersion);
    if (properties.apiVersion < VK_API_VERSION_1_1)
        return check_capabilities(properties.apiVersion, nullptr, 0);
    // The core renders offscreen to BGRA8 and copies to a buffer. Surface
    // presentation and swapchain extensions are not part of this path.
    uint32_t queues = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(device, &queues, nullptr);
    std::vector<VkQueueFamilyProperties> families(queues);
    if (queues) vkGetPhysicalDeviceQueueFamilyProperties(device, &queues, families.data());
    if (std::none_of(families.begin(), families.end(), [](const auto& f) {
            return f.queueCount && (f.queueFlags & VK_QUEUE_GRAPHICS_BIT);
        })) return {"Vulkan 设备缺少图形队列"};
    VkImageFormatProperties image{};
    const auto result = vkGetPhysicalDeviceImageFormatProperties(device, VK_FORMAT_B8G8R8A8_UNORM,
        VK_IMAGE_TYPE_2D, VK_IMAGE_TILING_OPTIMAL,
        VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, 0, &image);
    if (result == VK_ERROR_FORMAT_NOT_SUPPORTED) return {"Vulkan 不支持 BGRA8 离屏渲染和回读"};
    if (result != VK_SUCCESS) return {"无法查询 Vulkan 离屏渲染能力"};
    if (image.maxExtent.width < 1280 || image.maxExtent.height < 720)
        return {"Vulkan 离屏缓冲区不支持 1280×720"};
    uint32_t count = 0;
    if (vkEnumerateDeviceExtensionProperties(device, nullptr, &count, nullptr) != VK_SUCCESS)
        return {nullptr, "extension enumeration unavailable"};
    std::vector<VkExtensionProperties> extensions(count);
    if (vkEnumerateDeviceExtensionProperties(device, nullptr, &count, extensions.data()) != VK_SUCCESS)
        return {nullptr, "extension enumeration incomplete"};
    return check_capabilities(properties.apiVersion, extensions.data(), count);
}

DriverCheck probe_driver() {
    const auto version = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(
        vkGetInstanceProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceVersion"));
    uint32_t api = VK_API_VERSION_1_0;
    if (!version || version(&api) != VK_SUCCESS || api < VK_API_VERSION_1_1)
        return {"此设备的 Vulkan 加载器不支持 1.1"};
    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "Horizon Native Runtime";
    app.apiVersion = api;
    VkInstanceCreateInfo info{};
    info.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    info.pApplicationInfo = &app;
    VkInstance instance{};
    if (vkCreateInstance(&info, nullptr, &instance) != VK_SUCCESS) return {"无法初始化 Vulkan"};
    VkPhysicalDevice first = VK_NULL_HANDLE;
    uint32_t count = 1;
    const auto status = vkEnumeratePhysicalDevices(instance, &count, &first);
    DriverCheck report{"未检测到可用的 Vulkan 图形设备"};
    if ((status == VK_SUCCESS || status == VK_INCOMPLETE) && count && first)
        report = check_driver(first);
    vkDestroyInstance(instance, nullptr);
    if (report.warning)
        __android_log_print(ANDROID_LOG_WARN, "HNR.Retail", "Advisory %s, letting core decide", report.warning);
    return report;
}

// One session per child process. Reuse the check done before a large SAF copy.
const DriverCheck& driver_check() {
    static const DriverCheck report = probe_driver();
    return report;
}

const char* run(JNIEnv* env, jclass activity, jmethodID loaded, jmethodID first_frame, const char* path) {
    // Resolve only the exact library packaged in the app. Keep it mapped
    // until the session process exits, including C++ thread-local teardown.
    void* library = dlopen("libhnr_suyu.so", RTLD_NOW | RTLD_LOCAL);
    if (!library) {
#if defined(__aarch64__)
        return "此设备未能载入内置 ARM64 核心";
#else
        return "完整游戏需要 ARM64 安卓设备";
#endif
    }
#define BIND(name) \
    auto name = reinterpret_cast<decltype(&retro_##name)>(dlsym(library, "retro_" #name)); \
    if (!name) return "内置运行核心接口不完整"
    BIND(api_version);
    BIND(set_environment);
    BIND(set_video_refresh);
    BIND(set_input_poll);
    BIND(set_input_state);
    BIND(set_controller_port_device);
    BIND(init);
    BIND(deinit);
    BIND(load_game);
    BIND(unload_game);
    BIND(run);
#undef BIND
    if (api_version() != RETRO_API_VERSION) return "运行核心版本不匹配";
    if (const char* error = driver_check().blocker) return error;
    set_environment(environment);
    if (!session->accepted_format) return "运行核心没有协商 XRGB8888 画面";
    set_video_refresh(video);
    set_input_poll(poll);
    set_input_state(input);
    if (stop.load()) return nullptr;
    init();
    if (stop.load()) {
        deinit();
        return nullptr;
    }
    set_controller_port_device(0, RETRO_DEVICE_JOYPAD);
    for (unsigned i = 1; i < 4; ++i) set_controller_port_device(i, RETRO_DEVICE_NONE);

    if (stop.load()) {
        deinit();
        return nullptr;
    }
    const retro_game_info game{path, nullptr, 0, nullptr};
    if (!load_game(&game)) {
        deinit();
        if (stop.load()) return nullptr;
        return "游戏加载失败，请核对本体完整性及本机配置是否匹配";
    }
    __android_log_write(ANDROID_LOG_INFO, "HNR.Retail", "retro_load_game succeeded");
    if (!stop.load()) env->CallStaticVoidMethod(activity, loaded);
    bool notified = false;
    auto next = Clock::now();
    while (!stop.load() && !session->shutdown && !env->ExceptionCheck()) {
        run();
        if (stop.load() || session->error) break;
        if (!notified && session->visible) {
            __android_log_print(ANDROID_LOG_INFO, "HNR.Retail", "First frame %dx%d",
                                session->buffer_width, session->buffer_height);
            env->CallStaticVoidMethod(activity, first_frame);
            if (env->ExceptionCheck()) break;
            notified = true;
        }
        next = std::max(next + std::chrono::nanoseconds(16666667), Clock::now());
        std::this_thread::sleep_until(next);
    }
    unload_game();
    deinit();
    __android_log_print(ANDROID_LOG_INFO, "HNR.Retail", "Core unloaded, posted frames %llu",
                        static_cast<unsigned long long>(session->presented));
    if (session->error) return session->error;
    if (stop.load()) return nullptr;
    return notified ? nullptr : "游戏在显示画面前退出";
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_RetailContent_driverBlocker(JNIEnv* env, jclass) {
    const char* error = driver_check().blocker;
    if (error) __android_log_write(ANDROID_LOG_WARN, "HNR.Retail", error);
    return error ? env->NewStringUTF(error) : nullptr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_RetailActivity_runCore(JNIEnv* env, jclass activity, jstring path,
                                                jstring system_dir, jstring save_dir, jobject surface) {
    if (started.test_and_set()) return env->NewStringUTF("当前游戏进程已使用，请从桌面重新启动");
    auto loaded = env->GetStaticMethodID(activity, "gameLoaded", "()V");
    if (!loaded) return nullptr;
    auto first = env->GetStaticMethodID(activity, "firstFrame", "()V");
    if (!first) return nullptr;
    UtfPath file(env, path), system(env, system_dir), saves(env, save_dir);
    if (env->ExceptionCheck()) return nullptr;
    if (!file.bytes || !system.bytes || !saves.bytes || !surface)
        return env->NewStringUTF("游戏路径或显示窗口不可用");
    std::unique_ptr<ANativeWindow, decltype(&ANativeWindow_release)> window(
        ANativeWindow_fromSurface(env, surface), &ANativeWindow_release);
    if (env->ExceptionCheck()) return nullptr;
    if (!window) return env->NewStringUTF("无法连接游戏显示窗口");
    Session state{window.get(), system.bytes, saves.bytes,
                  ANativeWindow_getWidth(window.get()), ANativeWindow_getHeight(window.get())};
    if (state.view_width <= 0 || state.view_height <= 0)
        return env->NewStringUTF("游戏窗口尺寸无效");
    session = &state;
    const char* error = run(env, activity, loaded, first, file.bytes);
    session = nullptr;
    return error && !env->ExceptionCheck() ? env->NewStringUTF(error) : nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_org_hnr_experimental_RetailActivity_controls(JNIEnv*, jclass, jint bits, jint lx, jint ly, jint rx, jint ry) {
    const auto axis = [](jint value) { return static_cast<int16_t>(std::clamp<int>(value, -32767, 32767)); };
    std::lock_guard<std::mutex> lock(input_mutex);
    pressed |= static_cast<uint16_t>(bits) & ~pending.buttons;
    pending = {static_cast<uint16_t>(bits), {{axis(lx), axis(ly)}, {axis(rx), axis(ry)}}};
}

extern "C" JNIEXPORT void JNICALL
Java_org_hnr_experimental_RetailActivity_requestStop(JNIEnv*, jclass) {
    stop.store(true);
}
