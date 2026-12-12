// SPDX-License-Identifier: MIT
// Android frontend for the bundled suyu v14.1.0 libretro core.
// The activity owns one session per dedicated process. All core entry points
// run on its worker thread. UI calls only update the pad and cancellation flag.
#include <android/native_window_jni.h>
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

bool draw(const uint8_t* source, unsigned width, unsigned height, size_t pitch,
          const ANativeWindow_Buffer& target, int left, int top, bool& has_content) {
    if (!target.bits || target.stride < target.width ||
        (target.format != WINDOW_FORMAT_RGBA_8888 && target.format != WINDOW_FORMAT_RGBX_8888) ||
        target.width < int(width) + left || target.height < int(height) + top) return false;
    auto* line = static_cast<uint32_t*>(target.bits);
    uint32_t first;
    std::memcpy(&first, source, sizeof(first));
    uint32_t variation = 0;
    for (int y = 0; y < target.height; ++y, line += target.stride) {
        if (y < top || y >= top + int(height)) {
            std::fill_n(line, target.width, 0xff000000u);
            continue;
        }
        std::fill_n(line, left, 0xff000000u);
        std::fill(line + left + width, line + target.width, 0xff000000u);
        const auto* row = source + (y - top) * pitch;
        for (unsigned x = 0; x < width; ++x) {
            uint32_t pixel;
            std::memcpy(&pixel, row + 4 * x, 4);
            variation |= pixel ^ first;
            // Native little-endian XRGB8888 is B,G,R,X in memory.
            line[left + x] = 0xff000000u | ((pixel & 0xffu) << 16) |
                             (pixel & 0xff00u) | ((pixel >> 16) & 0xffu);
        }
    }
    // Exclude the fallback black frame, solid clears, and alpha-only changes.
    has_content = (variation & 0x00ffffffu) != 0;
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
            s.error = "无法设置游戏显示缓冲区";
            return;
        }
        s.buffer_width = w;
        s.buffer_height = h;
    }
    ANativeWindow_Buffer buffer{};
    if (ANativeWindow_lock(s.window, &buffer, nullptr) != 0) {
        s.error = "游戏显示窗口已失效";
        return;
    }
    bool has_content = false;
    const bool ok = draw(static_cast<const uint8_t*>(frame), width, height, pitch, buffer,
                         (w - int(width)) / 2, (h - int(height)) / 2, has_content);
    if (ANativeWindow_unlockAndPost(s.window) != 0 || !ok) s.error = "游戏画面提交失败";
    else if (has_content) s.visible = true;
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

// Check the Android driver separately from the core. An installed Vulkan
// loader can create an instance even if there is no GPU behind it.
const char* check_driver(VkPhysicalDevice device) {
    VkPhysicalDeviceProperties properties{};
    vkGetPhysicalDeviceProperties(device, &properties);
    if (properties.apiVersion < VK_API_VERSION_1_1) return "游戏核心需要 Vulkan 1.1 或更高版本";
    uint32_t count = 0;
    if (vkEnumerateDeviceExtensionProperties(device, nullptr, &count, nullptr) != VK_SUCCESS)
        return "读取 Vulkan 扩展失败";
    std::vector<VkExtensionProperties> extensions(count);
    if (vkEnumerateDeviceExtensionProperties(device, nullptr, &count, extensions.data()) != VK_SUCCESS)
        return "读取 Vulkan 扩展失败";
    // Mandatory in the bundled core's vulkan_device.h. The core still
    // decides whether the remaining driver features meet its requirements.
    struct Required { const char* name; const char* error; };
    constexpr Required required[] = {
        {"VK_EXT_vertex_attribute_divisor", "驱动缺少 VK_EXT_vertex_attribute_divisor"},
        {"VK_KHR_driver_properties", "驱动缺少 VK_KHR_driver_properties"},
        {"VK_KHR_sampler_mirror_clamp_to_edge", "驱动缺少 VK_KHR_sampler_mirror_clamp_to_edge"},
        {"VK_KHR_shader_float_controls", "驱动缺少 VK_KHR_shader_float_controls"},
    };
    for (const auto& entry : required) {
        if (std::none_of(extensions.begin(), extensions.end(), [&](const auto& ext) {
            return std::strcmp(entry.name, ext.extensionName) == 0;
        })) return entry.error;
    }
    return nullptr;
}

const char* vulkan_issue() {
    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "Horizon Native Runtime";
    app.apiVersion = VK_API_VERSION_1_0;
    VkInstanceCreateInfo info{};
    info.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    info.pApplicationInfo = &app;
    VkInstance instance{};
    if (vkCreateInstance(&info, nullptr, &instance) != VK_SUCCESS) return "无法初始化 Vulkan";
    uint32_t count = 0;
    const char* issue = "未检测到可用的 Vulkan 图形设备";
    if (vkEnumeratePhysicalDevices(instance, &count, nullptr) == VK_SUCCESS && count) {
        std::vector<VkPhysicalDevice> devices(count);
        if (vkEnumeratePhysicalDevices(instance, &count, devices.data()) == VK_SUCCESS) {
            for (uint32_t i = 0; i < count; ++i) {
                issue = check_driver(devices[i]);
                if (!issue) break;
            }
        }
    }
    vkDestroyInstance(instance, nullptr);
    return issue;
}

const char* run(JNIEnv* env, jclass activity, jmethodID first_frame, const char* path) {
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

    const bool configured = access((std::string(session->system) + "/suyu/keys/prod.keys").c_str(), R_OK) == 0;
    const char* driver_error = vulkan_issue();
    if (configured && driver_error) {
        deinit();
        return driver_error;
    }
    const retro_game_info game{path, nullptr, 0, nullptr};
    if (!load_game(&game)) {
        deinit();
        if (stop.load()) return nullptr;
        // v14.1.0 Android stores its data under <system>/suyu, including
        // NAND and keys. GET_SAVE_DIRECTORY does not override that root.
        if (!configured) return driver_error ? "缺少本机运行资料，Vulkan 检查未通过"
                                             : "缺少本机运行资料，未能打开游戏包";
        return "核心未能启动游戏，请检查游戏本体、运行资料与设备的 Vulkan 支持";
    }
    bool notified = false;
    auto next = Clock::now();
    const auto deadline = next + std::chrono::seconds(120);
    while (!stop.load() && !session->shutdown) {
        run();
        if (stop.load() || session->error) break;
        if (!notified && session->visible) {
            env->CallStaticVoidMethod(activity, first_frame);
            if (env->ExceptionCheck()) break;
            notified = true;
        }
        if (!notified && Clock::now() >= deadline) {
            session->error = "游戏启动超时，未收到可显示的画面";
            break;
        }
        next = std::max(next + std::chrono::nanoseconds(16666667), Clock::now());
        std::this_thread::sleep_until(next);
    }
    unload_game();
    deinit();
    if (stop.load()) return nullptr;
    if (session->error) return session->error;
    return notified ? nullptr : "游戏在显示画面前退出";
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_RetailActivity_runCore(JNIEnv* env, jclass activity, jstring path,
                                                jstring system_dir, jstring save_dir, jobject surface) {
    if (started.test_and_set()) return env->NewStringUTF("当前游戏进程已使用，请从桌面重新启动");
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
    const char* error = run(env, activity, first, file.bytes);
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
