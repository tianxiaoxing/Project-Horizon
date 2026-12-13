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
#include "retail_vulkan.hpp"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <cstdio>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

namespace {
using Clock = std::chrono::steady_clock;
std::atomic<bool> stop{false};
std::atomic_flag started = ATOMIC_FLAG_INIT;

// Surface changes are independent of guest lifetime. The UI publishes a new
// reference. The core thread holds its own reference for one callback cycle.
using Window = std::shared_ptr<ANativeWindow>;
std::mutex window_mutex;
std::condition_variable wake;
Window display;
unsigned generation = 0;

void set_display(Window next) {
    {
        std::lock_guard<std::mutex> guard(window_mutex);
        display.swap(next);
        ++generation;
    }
    wake.notify_all();
}

Window wait_display(unsigned& revision, retro_audio_set_state_callback_t state = nullptr) {
    std::unique_lock<std::mutex> lock(window_mutex);
    // With Oboe output the core exposes its CPU/GPU pause via set_state.
    // Never call out to the core with the UI's window mutex held.
    while (!display && !stop.load()) {
        if (state) {
            lock.unlock();
            state(false);
            lock.lock();
        }
        wake.wait(lock, []{return display || stop.load();});
        if (state && !stop.load()) {
            lock.unlock();
            state(true);
            lock.lock();
        }
    }
    revision = generation;
    return stop.load() ? Window{} : display;
}

struct Pad {
    uint16_t buttons = 0;
    int16_t sticks[2][2]{};
};
std::mutex input_mutex;
Pad pending, polled;
uint16_t pressed = 0;
// Zero is released. Other values are one plus the row-major 720p coordinate.
int finger = 0, fingerDown = 0, polledFinger = 0;
uint64_t polls_with_input = 0;

// A controller motor callback can run on a core worker. Only the emulation
// thread calls JNI, and Android receives bounded pulses if that thread stalls.
std::atomic<bool> can_rumble{false};
std::atomic<uint16_t> strong_motor{0}, weak_motor{0};
std::atomic<uint64_t> motor_requests{0};
bool set_motor(unsigned port, retro_rumble_effect effect, uint16_t strength) {
    if (port || !can_rumble.load() || stop.load()) return false;
    if (effect == RETRO_RUMBLE_STRONG) strong_motor.store(strength);
    else if (effect == RETRO_RUMBLE_WEAK) weak_motor.store(strength);
    else return false;
    ++motor_requests;
    return true;
}
int motor_level() {
    unsigned strength = std::max<unsigned>(strong_motor.load(), weak_motor.load() / 2u);
    return static_cast<int>((strength + 256u) / 257u);
}

void poll() {
    std::lock_guard<std::mutex> lock(input_mutex);
    polled = pending;
    polledFinger = fingerDown ? fingerDown : finger;
    fingerDown = 0;
    // Preserve a press and release that both arrived between two frames.
    polled.buttons |= pressed;
    if (polled.buttons || polled.sticks[0][0] || polled.sticks[0][1] ||
        polled.sticks[1][0] || polled.sticks[1][1]) ++polls_with_input;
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
    bool window_lost = false;
    const char* error = nullptr;
    uint64_t presented = 0;
    uint64_t black = 0, repeated = 0, held = 0;
    Clock::time_point black_since{};
    retro_audio_set_state_callback_t set_state = nullptr;
    bool compatibility = false;
    bool vulkan = false;
    std::unique_ptr<hnr::RetailPresenter> presenter{};
    VkResult present_error = VK_SUCCESS;
    int shader_peak = -1, shaders = -1;
    float game_fps = -1;
};

// With host audio and Vulkan readback the environment, input and video
// callbacks are synchronous calls made from the libretro frontend thread.
thread_local Session* session = nullptr;

const char* option(const char* key) {
    if (!key) return nullptr;
    const bool accurate = session && session->compatibility;
    if (!std::strcmp(key, "suyu_use_docked")) return "No";
    if (!std::strcmp(key, "suyu_resolution")) return "1x";
    if (!std::strcmp(key, "suyu_cpu_accuracy")) return accurate ? "Accurate" : "Auto";
    if (!std::strcmp(key, "suyu_scaling_filter")) return accurate ? "NearestNeighbor" : "Bilinear";
    if (!std::strcmp(key, "suyu_anti_aliasing")) return "None";
    if (!std::strcmp(key, "suyu_online_enable")) return "Disabled";
    if (!std::strcmp(key, "suyu_show_perf")) return "On";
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
    case RETRO_ENVIRONMENT_SET_AUDIO_CALLBACK:
        session->set_state = static_cast<retro_audio_callback*>(data)->set_state;
        return session->set_state != nullptr;
    case RETRO_ENVIRONMENT_SET_MESSAGE: {
        // Only consume the numerical status emitted by this pinned core.
        const char* message = static_cast<retro_message*>(data)->msg;
        float fps = 0;
        if (!message || std::sscanf(message, "Game %f FPS", &fps) != 1 || !std::isfinite(fps)) return false;
        session->game_fps = fps;
        int count = 0;
        if (std::strstr(message, " shader")) std::sscanf(message, "Game %*f FPS · %d", &count);
        session->shaders = count;
        session->shader_peak = std::max(session->shader_peak, count);
        return true;
    }
    case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        *static_cast<const char**>(data) = session->system;
        return true;
    case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
        *static_cast<const char**>(data) = session->saves;
        return true;
    case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
        session->accepted_format = *static_cast<retro_pixel_format*>(data) == RETRO_PIXEL_FORMAT_XRGB8888;
        return session->accepted_format;
    case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE:
        if (!can_rumble.load()) return false;
        static_cast<retro_rumble_interface*>(data)->set_rumble_state = set_motor;
        return true;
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

// Most frames are rejected by the probe immediately. Confirm every RGB
// pixel on candidate frames, ignoring pitch padding and unused X bytes.
bool is_black(const uint8_t* data, unsigned w, unsigned h, size_t pitch) {
    for (unsigned y : {h/2, h/4, 0u}) {
        uint32_t pixel;
        std::memcpy(&pixel, data + y*pitch + (w/2)*4, 4);
        if (pixel & 0xffffffu) return false;
    }
    for (unsigned y = 0; y < h; ++y) {
        uint32_t bits = 0;
        const auto* line = data + pitch*y;
        for (unsigned x = 0; x < w; ++x) {
            uint32_t pixel;
            std::memcpy(&pixel, line + 4*x, 4);
            bits |= pixel;
        }
        if (bits & 0xffffffu) return false;
    }
    return true;
}

void video(const void* frame, unsigned width, unsigned height, size_t pitch) {
    if (!session || stop.load() || session->error) return;
    if (!frame) { ++session->repeated; return; }
    auto& s = *session;
    if (!s.accepted_format || frame == RETRO_HW_FRAME_BUFFER_VALID || !width || !height ||
        width > 5120 || height > 2880 || pitch < 4u * width || pitch > 65536) {
        s.error = "核心返回了不支持的画面格式";
        return;
    }

    const bool black = is_black(static_cast<const uint8_t*>(frame), width, height, pitch);
    if (black) {
        ++s.black;
        const auto now = Clock::now();
        if (s.black_since == Clock::time_point{}) s.black_since = now;
        if (s.compatibility && s.visible && now - s.black_since < std::chrono::milliseconds(150)) {
            ++s.held;
            return;
        }
    } else s.black_since = {};
    if (s.vulkan) {
        auto* data = static_cast<const uint8_t*>(frame);
        if (s.presenter && (s.presenter->width != width || s.presenter->height != height))
            s.presenter.reset();
        if (!s.presenter) s.presenter = hnr::open_presenter(s.window, width, height, s.present_error);
        if (s.presenter) s.present_error = s.presenter->present(data, pitch);
        if (s.present_error != VK_SUCCESS) {
            s.window_lost = s.present_error == VK_ERROR_OUT_OF_DATE_KHR ||
                            s.present_error == VK_ERROR_SURFACE_LOST_KHR;
            s.error = s.presenter ? "HNR Vulkan 提交失败，可切回标准显示" : "HNR Vulkan 显示初始化失败，可切回标准显示";
            s.presenter.reset();
            return;
        }
        s.buffer_width = width;
        s.buffer_height = height;
        // Count only visible, successfully presented frames. Ignore X and row padding.
        if (!black && !s.visible) {
            uint32_t first;
            std::memcpy(&first, data, 4);
            for (unsigned y = 0; y < height && !s.visible; ++y) {
                for (unsigned x = 0; x < width; ++x) {
                    uint32_t pixel;
                    std::memcpy(&pixel, data + y*pitch + x*4, 4);
                    if ((pixel ^ first) & 0xffffffu) { s.visible = true; break; }
                }
            }
        }
        if (s.visible && !black) ++s.presented;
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
        s.window_lost = true;
        s.error = "游戏显示窗口已失效";
        return;
    }
    bool has_content = s.visible;
    const bool ok = draw(static_cast<const uint8_t*>(frame), width, height, pitch, buffer, has_content);
    if (ANativeWindow_unlockAndPost(s.window) != 0) {
        s.window_lost = true;
        s.error = "游戏画面提交失败";
    } else if (!ok) s.error = "游戏显示缓冲区格式无效";
    else if (has_content && !black) {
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

char gpu_description[420]{};
DriverCheck check_driver(VkPhysicalDevice device) {
    VkPhysicalDeviceProperties properties{};
    vkGetPhysicalDeviceProperties(device, &properties);
    __android_log_print(ANDROID_LOG_INFO, "HNR.Retail", "GPU0 %s Vulkan %u.%u driver %u",
        properties.deviceName, VK_VERSION_MAJOR(properties.apiVersion),
        VK_VERSION_MINOR(properties.apiVersion), properties.driverVersion);
    VkPhysicalDeviceFeatures features{};
    vkGetPhysicalDeviceFeatures(device, &features);
    std::snprintf(gpu_description, sizeof(gpu_description),
        "GPU %.255s · Vulkan %u.%u.%u · driver %u · 系统纹理 BC %s / ASTC LDR %s",
        properties.deviceName, VK_VERSION_MAJOR(properties.apiVersion), VK_VERSION_MINOR(properties.apiVersion),
        VK_VERSION_PATCH(properties.apiVersion), properties.driverVersion,
        features.textureCompressionBC ? "支持" : "未声明",
        features.textureCompressionASTC_LDR ? "支持" : "未声明");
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
    BIND(get_system_info);
    BIND(get_system_av_info);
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
    auto has_motor = env->GetStaticMethodID(activity, "hasMotor", "()Z");
    if (!has_motor) return nullptr;
    auto vibrate = env->GetStaticMethodID(activity, "motor", "(I)V");
    if (!vibrate) return nullptr;
    can_rumble = env->CallStaticBooleanMethod(activity, has_motor);
    if (env->ExceptionCheck()) return nullptr;
    auto pulse = env->GetStaticMethodID(activity, "framePulse", "(JJJI)V");
    if (!pulse) return nullptr;
    auto progress = env->GetStaticMethodID(activity, "coreStep", "(Ljava/lang/String;)V");
    if (!progress) return nullptr;
    auto report = [&](const std::string& line) {
        if (env->ExceptionCheck()) return;
        jstring value = env->NewStringUTF(line.c_str());
        if (!value) return;
        env->CallStaticVoidMethod(activity, progress, value);
        env->DeleteLocalRef(value);
    };
    retro_system_info info{};
    get_system_info(&info);
    if (!info.need_fullpath || !info.library_name || !info.library_version)
        return "内置核心不支持原文件加载";
    report(std::string(info.library_name) + " " + info.library_version + " · retro_init");
    if (env->ExceptionCheck()) return nullptr;
    set_environment(environment);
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
    report(std::string("核心已初始化 · Oboe 直出 · 手机震动") +
           (can_rumble.load() ? "可用" : "关闭或不可用") + " · retro_load_game");
    if (env->ExceptionCheck() || stop.load()) {
        deinit();
        return nullptr;
    }
    if (!load_game(&game)) {
        report("retro_load_game 失败");
        deinit();
        if (stop.load()) return nullptr;
        return "游戏加载失败，请核对本体完整性及本机配置是否匹配";
    }
    __android_log_write(ANDROID_LOG_INFO, "HNR.Retail", "retro_load_game succeeded");
    report(session->set_state ? "核心支持窗口暂离暂停" : "核心未提供暂停回调");
    retro_system_av_info av{};
    get_system_av_info(&av);
    const double hz = av.timing.fps;
    if (!session->accepted_format || !std::isfinite(hz) || hz < 1.0 || hz > 240.0) {
        unload_game();
        deinit();
        return "运行核心返回了无效的画面参数";
    }
    const auto interval = std::chrono::nanoseconds(static_cast<int64_t>(1e9 / hz));
    if (!stop.load()) env->CallStaticVoidMethod(activity, loaded, static_cast<jfloat>(hz));
    bool notified = false;
    unsigned last_revision = 0;
    auto next = Clock::now();
    auto sample = next;
    uint64_t previous_frames = 0;
    auto heartbeat = next;
    auto motor_refresh = next;
    int last_level = 0;
    auto metrics = [&] {
        const auto now = Clock::now();
        const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(now - sample).count();
        const uint64_t delta = session->presented - previous_frames;
        std::string line = "已提交画面 " + std::to_string(session->presented) + " · 含输入的轮询 " +
            std::to_string(polls_with_input) + " · 缓冲区 " + std::to_string(session->buffer_width) +
            "×" + std::to_string(session->buffer_height);
        if (ms >= 1000) line += " · 近 " + std::to_string(ms) + " ms 新增 " + std::to_string(delta) + " 帧";
        if (ms >= 15000 && !delta) line += " · 未收到新画面";
        line += " · 纯黑 " + std::to_string(session->black) + " · 保留前帧 " +
            std::to_string(session->held) + " · 重复 " + std::to_string(session->repeated);
        if (session->game_fps >= 0) {
            line += " · 核心 FPS " + std::to_string(std::lround(session->game_fps)) +
                " · 采样中同时编译着色器峰值 " + std::to_string(session->shader_peak);
            session->shader_peak = -1;
            session->game_fps = -1;
        }
        line += " · 震动指令 " + std::to_string(motor_requests.load());
        report(line);
        previous_frames = session->presented;
        sample = now;
    };
    while (!stop.load() && !session->shutdown && !env->ExceptionCheck()) {
        unsigned revision;
        auto window = wait_display(revision, session->set_state);
        if (!window) break;
        if (last_revision != revision) {
            last_revision = revision;
            session->presenter.reset();
            session->buffer_width = session->buffer_height = 0;
            session->view_width = ANativeWindow_getWidth(window.get());
            session->view_height = ANativeWindow_getHeight(window.get());
            if (session->view_width <= 0 || session->view_height <= 0) {
                session->error = "游戏窗口尺寸无效";
                break;
            }
            session->black_since = {};
            sample = next = Clock::now();
            previous_frames = session->presented;
        }
        session->window = window.get();
        run();
        session->window = nullptr;
        if (can_rumble.load() && !env->ExceptionCheck()) {
            const int level = motor_level();
            const auto now = Clock::now();
            if ((level && (!last_level || now >= motor_refresh)) || (!level && last_level)) {
                env->CallStaticVoidMethod(activity, vibrate, level);
                motor_refresh = now + std::chrono::milliseconds(85);
                last_level = level;
            }
        }
        if (session->window_lost) {
            std::unique_lock<std::mutex> lock(window_mutex);
            wake.wait_for(lock, std::chrono::milliseconds(300), [&]{ return generation != revision || stop.load(); });
            if (generation != revision || stop.load()) {
                session->error = nullptr;
                session->present_error = VK_SUCCESS;
            }
            session->window_lost = false;
        }
        if (stop.load() || session->error) break;
        if (!notified && session->visible) {
            __android_log_print(ANDROID_LOG_INFO, "HNR.Retail", "First frame %dx%d",
                                session->buffer_width, session->buffer_height);
            env->CallStaticVoidMethod(activity, first_frame);
            if (env->ExceptionCheck()) break;
            notified = true;
        }
        if (Clock::now() >= heartbeat) {
            env->CallStaticVoidMethod(activity, pulse, static_cast<jlong>(session->presented),
                static_cast<jlong>(session->black), static_cast<jlong>(session->repeated), session->shaders);
            if (env->ExceptionCheck()) break;
            heartbeat = Clock::now() + std::chrono::milliseconds(500);
        }
        if (Clock::now() - sample >= std::chrono::seconds(15)) {
            metrics();
        }
        next = std::max(next + interval, Clock::now());
        std::this_thread::sleep_until(next);
    }
    can_rumble = false;
    if (last_level && !env->ExceptionCheck()) env->CallStaticVoidMethod(activity, vibrate, 0);
    metrics();
    report("retro_unload_game");
    unload_game();
    deinit();
    report("核心已卸载 · retro_deinit 完成");
    __android_log_print(ANDROID_LOG_INFO, "HNR.Retail", "Core unloaded, posted frames %llu",
                        static_cast<unsigned long long>(session->presented));
    if (session->error) return session->error;
    if (stop.load()) return nullptr;
    return notified ? nullptr : "游戏在显示画面前退出";
}
} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_RetailContent_driverSummary(JNIEnv* env, jclass) {
    const auto& gpu = driver_check();
    std::string summary = gpu_description[0] ? gpu_description : "Vulkan";
    if (gpu.blocker) summary += std::string(" · ") + gpu.blocker;
    else {
        summary += " · BGRA8 离屏预检通过";
        if (gpu.warning) summary += std::string(" · 提示 ") + gpu.warning;
    }
    return env->NewStringUTF(summary.c_str());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_org_hnr_experimental_RetailActivity_bindSurface(JNIEnv* env, jclass, jobject surface) {
    Window next;
    if (surface) {
        ANativeWindow* target = ANativeWindow_fromSurface(env, surface);
        if (!target) return JNI_FALSE;
        next = Window(target, ANativeWindow_release);
    }
    set_display(std::move(next));
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_RetailContent_driverBlocker(JNIEnv* env, jclass) {
    const char* error = driver_check().blocker;
    if (error) __android_log_write(ANDROID_LOG_WARN, "HNR.Retail", error);
    return error ? env->NewStringUTF(error) : nullptr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_RetailActivity_runCore(JNIEnv* env, jclass activity, jstring path,
                                                jstring system_dir, jstring save_dir, jint graphics) {
    if (started.test_and_set()) return env->NewStringUTF("当前游戏进程已使用，请从桌面重新启动");
    auto loaded = env->GetStaticMethodID(activity, "gameLoaded", "(F)V");
    if (!loaded) return nullptr;
    auto first = env->GetStaticMethodID(activity, "firstFrame", "()V");
    if (!first) return nullptr;
    UtfPath file(env, path), system(env, system_dir), saves(env, save_dir);
    if (env->ExceptionCheck()) return nullptr;
    if (!file.bytes || !system.bytes || !saves.bytes)
        return env->NewStringUTF("游戏路径不可用");
    Session state{nullptr, system.bytes, saves.bytes, 0, 0};
    state.compatibility = graphics == 1;
    state.vulkan = graphics == 2;
    session = &state;
    const char* error = run(env, activity, loaded, first, file.bytes);
    session = nullptr;
    if (error && !env->ExceptionCheck() && state.present_error != VK_SUCCESS) {
        auto details = std::string(error) + " · VkResult " + std::to_string(int(state.present_error));
        return env->NewStringUTF(details.c_str());
    }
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
    {
        std::lock_guard<std::mutex> guard(window_mutex);
        stop.store(true);
    }
    wake.notify_all();
}

extern "C" JNIEXPORT void JNICALL
Java_org_hnr_experimental_RetailActivity_screenPoint(JNIEnv*, jclass, jint point) {
    std::lock_guard<std::mutex> lock(input_mutex);
    if (point < 0) fingerDown = 0; // Cancel a pending tap on focus loss.
    if (point > 0 && !finger) fingerDown = point;
    finger = std::clamp<int>(point, 0, 1280*720);
}

bool hnr_pad_state(int* values) {
    if (stop.load()) return true;
    if (!values) return false; // precompile stop query, never consume controls
    poll();
    values[0] = polled.buttons;
    values[5] = polledFinger;
    for (int stick = 0; stick < 2; ++stick)
        for (int axis = 0; axis < 2; ++axis)
            values[1 + 2*stick + axis] = polled.sticks[stick][axis];
    return false;
}
