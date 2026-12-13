// SPDX-License-Identifier: MIT
// Native Android callback test, built separately from the app. Exercise the
// actual ANativeWindow producer and read its output via an ImageReader.
// Default input is synthetic. --rgbx accepts a single raw 1280x720 frame on stdin.
// After preparing the app's NDK and libretro.h, run from the repository root:
// $clang = 'work/native-toolchain/android-ndk-r28c/toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe'
// & $clang --target=x86_64-linux-android26 -std=c++17 -O2 -Wall -Wextra -Werror -Iwork/021 -Iwork/android-compat-build/native-x86_64 -static-libstdc++ android/tests/RetailSurfaceSmoke.cpp android/native/graphics_vulkan.cpp android/native/retail_vulkan.cpp android/native/nvn_resources.cpp -landroid -lmediandk -lvulkan -llog -ldl -o work/021/smoke
// $adb = 'work/android-tools/platform-tools/adb.exe'
// & $adb -s $serial push work/021/smoke /data/local/tmp/hnr-retail-check
// & $adb -s $serial shell chmod 700 /data/local/tmp/hnr-retail-check
// & $adb -s $serial shell /data/local/tmp/hnr-retail-check
#include "../native/retail.cpp"
#include "../native/graphics.hpp"
#include "../native/nvn_resources.h"

#include <media/NdkImageReader.h>
#include <cstdio>
#include <cstdlib>
#include <vector>

#define CHECK(expression) do { if (!(expression)) { \
    std::fprintf(stderr, "FAIL at line %d: %s\n", __LINE__, #expression); \
    std::exit(1); \
} } while (false)

namespace {
constexpr int W = 1280, H = 720;

void expect_empty(AImageReader* reader) {
    AImage* image = nullptr;
    CHECK(AImageReader_acquireNextImage(reader, &image) == AMEDIA_IMGREADER_NO_BUFFER_AVAILABLE);
}

void check_frame(AImageReader* reader, int width, int height, uint32_t solid, bool pattern) {
    // Non-pixel-aligned pitch and differing unused high bytes expose reads
    // of row padding and false positive first-frame notifications.
    const bool packed = width == W && height == H && solid == 0;
    const size_t pitch = width * 4 + (packed ? 0 : 7);
    std::vector<uint8_t> bytes(pitch * height, 0xed);
    const uint32_t rgb[4] = {0xff0000, 0x00ff00, 0x0000ff, 0x12a7c5};
    const uint8_t rgba[4][4] = {{255,0,0,255}, {0,255,0,255}, {0,0,255,255}, {18,167,197,255}};
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const uint32_t alpha = packed ? 0xff000000u : uint32_t(x) << 24;
            const uint32_t pixel = (pattern ? rgb[(x + y) % 4] : solid) | alpha;
            std::memcpy(bytes.data() + pitch * y + x * 4, &pixel, 4);
        }
    }
    video(bytes.data(), width, height, pitch);
    CHECK(!session->error && session->visible == pattern);

    AImage* image = nullptr;
    CHECK(AImageReader_acquireNextImage(reader, &image) == AMEDIA_OK);
    int w, h, stride, length;
    uint8_t* data = nullptr;
    CHECK(AImage_getWidth(image, &w) == AMEDIA_OK && w == W);
    CHECK(AImage_getHeight(image, &h) == AMEDIA_OK && h == H);
    CHECK(AImage_getPlaneRowStride(image, 0, &stride) == AMEDIA_OK && stride >= W * 4);
    CHECK(AImage_getPlaneData(image, 0, &data, &length) == AMEDIA_OK && data);
    CHECK(length >= (H - 1) * stride + W * 4);
    const uint8_t fill[] = {uint8_t(solid >> 16), uint8_t(solid >> 8), uint8_t(solid), 255};
    const uint8_t black[] = {0, 0, 0, 255};
    for (int y = 0; y < H; ++y) {
        for (int x = 0; x < W; ++x) {
            const int u = x - (W - width) / 2, v = y - (H - height) / 2;
            const bool bar = u < 0 || u >= width || v < 0 || v >= height;
            const auto* expected = bar ? black : pattern ? rgba[(u + v) % 4] : fill;
            CHECK(std::memcmp(data + y * stride + x * 4, expected, 4) == 0);
        }
    }
    AImage_delete(image);
}

void test_fixed_buffers() {
    const uint32_t src[] = {0x00ff0000,0x000000ff,0xff00ff00,0x00123456};
    constexpr uint32_t sentinel = 0xdeadbeef;
    std::vector<uint32_t> out(8 * 4, sentinel);
    ANativeWindow_Buffer target{};
    target.width = 6;
    target.height = 4;
    target.stride = 8;
    target.format = WINDOW_FORMAT_RGBX_8888;
    target.bits = out.data();
    bool visible = false;
    CHECK(draw(reinterpret_cast<const uint8_t*>(src), 2, 2, 8, target, visible) && visible);
    for (int row = 0; row < 4; ++row) {
        const auto* pixels = out.data() + 8 * row;
        CHECK(pixels[0] == 0xff000000 && pixels[5] == 0xff000000);
        CHECK(pixels[1] == pixels[2] && pixels[3] == pixels[4]);
        CHECK(pixels[1] == (row < 2 ? 0xff0000ff : 0xff00ff00));
        CHECK(pixels[3] == (row < 2 ? 0xffff0000 : 0xff563412));
        CHECK(pixels[6] == sentinel && pixels[7] == sentinel);
    }
    target.width = 2;
    target.height = 1;
    visible = false;
    CHECK(draw(reinterpret_cast<const uint8_t*>(src), 4, 1, 16, target, visible) && visible);
    CHECK(out[0] == 0xff0000ff && out[1] == 0xff00ff00);
    std::puts("PASS fixed-size Surface resampling, letterbox, RGBX and padded stride");
}

void test_input() {
    const auto send = Java_org_hnr_experimental_RetailActivity_controls;
    for (unsigned id = 0; id < 16; ++id) {
        // Simulate a key pressed and released entirely between two polls.
        send(nullptr, nullptr, 1 << id, 0, 0, 0, 0);
        send(nullptr, nullptr, 0, 0, 0, 0, 0);
        poll();
        for (unsigned button = 0; button < 16; ++button)
            CHECK(input(0, RETRO_DEVICE_JOYPAD, 0, button) == (button == id));
        poll();
        CHECK(input(0, RETRO_DEVICE_JOYPAD, 0, id) == 0);
    }
    const int held = (1 << RETRO_DEVICE_ID_JOYPAD_A) | (1 << RETRO_DEVICE_ID_JOYPAD_R3);
    send(nullptr, nullptr, held, -40000, 24000, 16384, 40000);
    for (int i = 0; i < 2; ++i) {
        poll();
        CHECK(uint16_t(input(0, RETRO_DEVICE_JOYPAD, 0, RETRO_DEVICE_ID_JOYPAD_MASK)) == held);
        CHECK(input(1, RETRO_DEVICE_JOYPAD, 0, RETRO_DEVICE_ID_JOYPAD_A) == 0);
        CHECK(input(0, RETRO_DEVICE_ANALOG, 0, 0) == -32767);
        CHECK(input(0, RETRO_DEVICE_ANALOG, 0, 1) == 24000);
        CHECK(input(0, RETRO_DEVICE_ANALOG, 1, 0) == 16384);
        CHECK(input(0, RETRO_DEVICE_ANALOG, 1, 1) == 32767);
    }
    send(nullptr, nullptr, 0, 0, 0, 0, 0);
    poll();
    CHECK(input(0, RETRO_DEVICE_JOYPAD, 0, RETRO_DEVICE_ID_JOYPAD_MASK) == 0);
    CHECK(input(0, RETRO_DEVICE_ANALOG, 1, 1) == 0);
    std::puts("PASS 16 tap latches, held chord, release, player isolation, dual sticks");
}
// Exercise the Vulkan driver and presentation together. This frame comes
// from the existing HNR Vulkan renderer, not from a console title.
void test_vulkan(AImageReader* reader) {
    CHECK(check_capabilities(VK_API_VERSION_1_0, nullptr, 0).blocker);
    DriverCheck limited = check_capabilities(VK_API_VERSION_1_1, nullptr, 0);
    CHECK(!limited.blocker && limited.warning);
    VkExtensionProperties divisor{};
    std::strcpy(divisor.extensionName, "VK_EXT_vertex_attribute_divisor");
    CHECK(check_capabilities(VK_API_VERSION_1_1, &divisor, 1).warning);
    CHECK(!check_capabilities(VK_API_VERSION_1_2, &divisor, 1).warning);
    const DriverCheck& gpu = driver_check();
    std::printf("GPU blocker: %s, advisory: %s\n", gpu.blocker ? gpu.blocker : "none",
                gpu.warning ? gpu.warning : "none");
    if (gpu.blocker) {
        std::puts("SKIP Vulkan presentation: headless device unavailable");
        return;
    }
    for (unsigned key : {0u, 1u << RETRO_DEVICE_ID_JOYPAD_RIGHT}) {
        Java_org_hnr_experimental_RetailActivity_controls(nullptr, nullptr, key, 0, 0, 0, 0);
        poll();
        unsigned x = input(0, RETRO_DEVICE_JOYPAD, 0, RETRO_DEVICE_ID_JOYPAD_RIGHT) ? 840 : 60;
        hnr::GraphicsFrame frame{W, H, 0xff082450u, {{x, 70, 120, 120, 0xffff9220u}}};
        std::vector<uint32_t> pixels;
        CHECK(hnr::render_vulkan(frame, pixels, true));
        CHECK(pixels.size() == W * H);
        video(pixels.data(), W, H, W * 4);
        CHECK(!session->error && session->visible);
        AImage* image = nullptr;
        CHECK(AImageReader_acquireNextImage(reader, &image) == AMEDIA_OK);
        int stride, length;
        uint8_t* data = nullptr;
        CHECK(AImage_getPlaneRowStride(image, 0, &stride) == AMEDIA_OK && stride >= W * 4);
        CHECK(AImage_getPlaneData(image, 0, &data, &length) == AMEDIA_OK);
        CHECK(length >= (H - 1) * stride + W * 4);
        for (unsigned col : {60u, 840u}) {
            const uint8_t* pixel = data + 100 * stride + 4 * col;
            const uint8_t orange[] = {255,146,32,255}, blue[] = {8,36,80,255};
            CHECK(!std::memcmp(pixel, col == x ? orange : blue, 4));
        }
        AImage_delete(image);
    }
    std::puts("PASS GPU0 Vulkan BGRA8 1280x720 to Surface: Right moves the colored region");
}
void test_resources() {
    // Two Z groups, two GOBs in Y. Check pitch, partial lanes and bounds.
    std::vector<uint8_t> src(8192);
    for (size_t i = 0; i < src.size(); ++i) src[i] = uint8_t(i + i / 512);
    std::vector<uint8_t> out(68 * 9, 0xee);
    CHECK(hnr_untile_slice(src.data(), src.size(), out.data(), out.size(), 65, 9, 2, 2, 2, 3)==0);
    CHECK(out[0] == 10 && out[16] == 42 && out[32] == 10 && out[68] == 26);
    CHECK(out[8*68+64] == 15 && out[8*68+65] == 0);
    CHECK(hnr_untile_slice(src.data(), 7680, out.data(), out.size(), 65, 9, 2, 2, 2, 3)<0);
    CHECK(hnr_untile_slice(src.data(), src.size(), out.data(), out.size()-1, 65, 9, 2, 2, 2, 3)<0);
    uint32_t spv[] = {0x07230203,0x10000,0,4,0, 0x40047,1,33,0, 0x40047,1,34,1,
                      0x40047,2,34,0, 0x40047,2,33,0, 0};
    HnrSlot slots[] = {{1,0,27},{1,1,27}};
    CHECK(hnr_link_spirv(spv,sizeof(spv),slots,1) < 0 && !spv[8]);
    CHECK(hnr_link_spirv(spv,sizeof(spv)-4,slots,2) < 0 && !spv[8]);
    CHECK(hnr_link_spirv(spv,sizeof(spv)-4,slots,1) == 1 && spv[8]==27 && !spv[20]);
    std::puts("PASS 3D block-linear GOB, bounds, SPIR-V set isolation and malformed input");
}

void test_presenter(bool read_frame) {
    AImageReader* reader = nullptr;
    CHECK(AImageReader_newWithUsage(W, H, AIMAGE_FORMAT_RGBA_8888,
        AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT, 3, &reader) == AMEDIA_OK);
    ANativeWindow* window = nullptr;
    CHECK(AImageReader_getWindow(reader, &window) == AMEDIA_OK && window);
    Session state{window, "/system-test", "/save-test", W, H};
    state.vulkan = state.accepted_format = true;
    session = &state;
    const int pitch = W*4+7;
    std::vector<uint8_t> source(pitch * H, 0xee);
    for (int y = 0; y < H; ++y) {
        auto row = &source[y*pitch];
        if (read_frame) CHECK(std::fread(row, 1, W*4, stdin) == W*4);
        for (int x = 0; x < W; ++x) {
            if (read_frame) std::swap(row[x*4], row[x*4+2]);
            else {
                row[x*4] = x;
                row[x*4+1] = y;
                row[x*4+2] = (x+y)/3;
            }
            row[x*4+3] = x+y;
        }
    }
    for (int i = 0; i < 6; ++i) {
        if (i == 4) state.presenter.reset();
        if (!read_frame) source[0] ^= 1;
        video(source.data(), W, H, pitch);
        if (state.error) std::fprintf(stderr, "%s (%d)\n", state.error, state.present_error);
        CHECK(!state.error && state.visible && state.presented == uint64_t(i+1));
        AImage* image = nullptr;
        CHECK(AImageReader_acquireNextImage(reader, &image)==AMEDIA_OK && image);
        int stride, length;
        uint8_t* data = nullptr;
        CHECK(AImage_getPlaneRowStride(image, 0, &stride) == AMEDIA_OK && stride >= W*4);
        CHECK(AImage_getPlaneData(image, 0, &data, &length) == AMEDIA_OK && data);
        CHECK(length >= (H-1)*stride + W*4);
        for (int y = 0; y < H; ++y)
            for (int x = 0; x < W; ++x) {
                const uint8_t* p = &source[pitch*y+4*x];
                const uint8_t* actual = &data[stride*y+4*x];
                CHECK(actual[0]==p[2] && actual[1]==p[1] && actual[2]==p[0] && actual[3]==255);
            }
        AImage_delete(image);
    }
    state.presenter.reset();
    session = nullptr;
    AImageReader_delete(reader);
    std::printf("PASS %s 1280x720 XRGB + padded pitch -> HNR Vulkan -> Android swapchain, 6 frames and recreation, exact RGBA\n",
                read_frame ? "stdin RGBX" : "pattern");
}
} // namespace

int main(int argc, char** argv) {
    test_resources();
    test_presenter(argc == 2 && std::strcmp(argv[1],"--rgbx")==0);
    test_input();
    test_fixed_buffers();
    AImageReader* reader = nullptr;
    CHECK(AImageReader_new(W, H, AIMAGE_FORMAT_RGBA_8888, 2, &reader) == AMEDIA_OK);
    ANativeWindow* window = nullptr;
    CHECK(AImageReader_getWindow(reader, &window) == AMEDIA_OK && window);
    Session state{window, "/system-test", "/save-test", W, H};
    session = &state;
    retro_rumble_interface motor{};
    CHECK(!environment(RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE, &motor));
    can_rumble = true;
    CHECK(environment(RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE, &motor));
    CHECK(!motor.set_rumble_state(1, RETRO_RUMBLE_STRONG, 65535));
    CHECK(motor.set_rumble_state(0, RETRO_RUMBLE_WEAK, 65535) && motor_level() == 128);
    CHECK(motor.set_rumble_state(0, RETRO_RUMBLE_STRONG, 65535) && motor_level() == 255);
    CHECK(motor.set_rumble_state(0, RETRO_RUMBLE_WEAK, 0));
    CHECK(motor.set_rumble_state(0, RETRO_RUMBLE_STRONG, 0) && motor_level() == 0);
    can_rumble = false;
    CHECK(!motor.set_rumble_state(0, RETRO_RUMBLE_STRONG, 10000));
    std::puts("PASS weak and strong motor mapping, stop, port and disabled state");

    retro_pixel_format format = RETRO_PIXEL_FORMAT_RGB565;
    CHECK(!environment(RETRO_ENVIRONMENT_SET_PIXEL_FORMAT, &format));
    format = RETRO_PIXEL_FORMAT_XRGB8888;
    CHECK(environment(RETRO_ENVIRONMENT_SET_PIXEL_FORMAT, &format));
    bool dupe = false;
    CHECK(environment(RETRO_ENVIRONMENT_GET_CAN_DUPE, &dupe) && dupe);
    video(nullptr, W, H, 0);
    expect_empty(reader);
    check_frame(reader, W, H, 0, false);
    check_frame(reader, W, H, 0x708090, false);
    std::puts("PASS repeated, black, solid and alpha-only frames excluded from first frame");

    check_frame(reader, W, H, 0, true);
    CHECK(state.presented == 1);
    check_frame(reader, 951, H, 0, true);
    check_frame(reader, W, 531, 0, true);
    CHECK(state.presented == 3);
    video(nullptr, W, H, 0);
    expect_empty(reader);
    std::puts("PASS Android Surface 1280x720 RGBA readback, padded XRGB rows, side and top bars");

    CHECK(state.black == 1 && state.repeated == 2);
    CHECK(!std::strcmp(option("suyu_scaling_filter"),"Bilinear"));
    state.compatibility = true;
    CHECK(!std::strcmp(option("suyu_cpu_accuracy"),"Accurate"));
    CHECK(!std::strcmp(option("suyu_scaling_filter"),"NearestNeighbor"));
    retro_message perf{"Game 19.7 FPS · 13 shaders", 90};
    CHECK(environment(RETRO_ENVIRONMENT_SET_MESSAGE, &perf) && state.shader_peak == 13);
    std::vector<uint32_t> black(W*H, 0x78000000);
    video(black.data(), W, H, W*4);
    expect_empty(reader);
    CHECK(state.held == 1 && state.black == 2 && state.presented == 3);
    black.back() |= 1;
    CHECK(!is_black(reinterpret_cast<const uint8_t*>(black.data()), W, H, W*4));
    black.back() &= 0xff000000;
    state.black_since -= std::chrono::milliseconds(170);
    video(black.data(), W, H, W*4);
    AImage* black_image = nullptr;
    CHECK(AImageReader_acquireNextImage(reader,&black_image)==AMEDIA_OK && black_image);
    AImage_delete(black_image);
    CHECK(state.held == 1 && state.black == 3 && state.presented == 3);
    std::puts("PASS short black frame hold, sustained black release, shader telemetry and filter selection");
    test_vulkan(reader);
    uint32_t pixel = 1;
    video(&pixel, W, H, W * 4 - 1);
    CHECK(state.error);
    expect_empty(reader);
    state.error = nullptr;
    video(RETRO_HW_FRAME_BUFFER_VALID, W, H, W * 4);
    CHECK(state.error);
    expect_empty(reader);
    state.error = nullptr;
    ANativeWindow_acquire(window);
    set_display(Window(window, ANativeWindow_release));
    unsigned revision;
    auto first = wait_display(revision);
    CHECK(first.get() == window);
    set_display({});
    static std::atomic<int> transitions{0};
    retro_audio_callback pause{};
    pause.set_state = [](bool enabled) { transitions += enabled ? 2 : 1; };
    CHECK(environment(RETRO_ENVIRONMENT_SET_AUDIO_CALLBACK,&pause));
    std::thread resume([window] {
        while (!transitions.load()) std::this_thread::yield();
        ANativeWindow_acquire(window);
        set_display(Window(window, ANativeWindow_release));
    });
    unsigned newer;
    CHECK(wait_display(newer,state.set_state).get() == window && newer > revision && transitions.load()==3);
    resume.join();
    first.reset();
    set_display({});
    std::thread cancel([] { Java_org_hnr_experimental_RetailActivity_requestStop(nullptr, nullptr); });
    CHECK(!wait_display(newer));
    cancel.join();
    CHECK(stop.load());
    std::puts("PASS detach, reattach, cancellation without a Surface");
    video(&pixel, 1, 1, 4);
    CHECK(!state.error);
    expect_empty(reader);
    std::puts("PASS invalid pitch, unexpected hardware frame, cancellation");
    session = nullptr;
    AImageReader_delete(reader);
    return 0;
}
