// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <jni.h>
#include <algorithm>
#include <new>
#include <vector>

namespace {
hnr::Fault read_image(JNIEnv* env, jbyteArray input, std::vector<uint8_t>& bytes) {
    const auto size = env->GetArrayLength(input);
    if (size < 0x80 || size > 16 * 1024 * 1024) return hnr::Fault::image;
    bytes.resize(static_cast<size_t>(size));
    env->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(bytes.data()));
    return env->ExceptionCheck() ? hnr::Fault::image : hnr::Fault::none;
}

void deliver_frame(JNIEnv* env, jintArray target, const hnr::GraphicsFrame& frame, bool software) {
    std::vector<uint32_t> pixels;
    const bool vulkan = !software && hnr::render_vulkan(frame, pixels);
    if (!vulkan) pixels = hnr::render_software(frame);
    const jint metadata[] = { static_cast<jint>(frame.width), static_cast<jint>(frame.height), vulkan ? 1 : 2 };
    env->SetIntArrayRegion(target, 0, hnr::kFrameMetadataInts, metadata);
    if (!env->ExceptionCheck()) {
        static_assert(sizeof(jint) == sizeof(uint32_t));
        env->SetIntArrayRegion(target, hnr::kFrameMetadataInts, static_cast<jsize>(pixels.size()),
                               reinterpret_cast<const jint*>(pixels.data()));
    }
}

class JniSession final : public hnr::SessionPort {
public:
    JniSession(JNIEnv* env, jobject signals, bool streamed, bool software)
        : env_(env), signals_(signals), streamed_(streamed), software_(software) {
        const auto cls = env_->GetObjectClass(signals_);
        if (!cls) return;
        stopped_ = env_->GetMethodID(cls, "stopped", "()Z");
        input_ = env_->GetMethodID(cls, "input", "()I");
        wait_button_ = env_->GetMethodID(cls, "waitButton", "()I");
        pace_ = env_->GetMethodID(cls, "pace", "(J)V");
        frame_ = env_->GetMethodID(cls, "onFrame", "([I)Z");
        audio_ = env_->GetMethodID(cls, "onAudio", "([SII)Z");
        played_ = env_->GetMethodID(cls, "playedFrames", "()J");
        read_volume_ = env_->GetMethodID(cls, "readVolume", "(J)[B");
        write_volume_ = env_->GetMethodID(cls, "commitVolume", "(J[B)Z");
        env_->DeleteLocalRef(cls);
    }

    bool valid() const { return !env_->ExceptionCheck() && stopped_ && input_ && wait_button_ && pace_ && frame_ && audio_ && played_ &&
            read_volume_ && write_volume_; }
    bool stopped() override {
        return env_->ExceptionCheck() || env_->CallBooleanMethod(signals_, stopped_) == JNI_TRUE;
    }
    uint32_t input() override {
        return env_->ExceptionCheck() ? 0 : static_cast<uint32_t>(env_->CallIntMethod(signals_, input_));
    }
    int wait_button() override {
        if (!streamed_ || stopped()) return -1;
        return env_->CallIntMethod(signals_, wait_button_);
    }
    void pace(uint64_t nanos) override {
        if (!env_->ExceptionCheck()) env_->CallVoidMethod(signals_, pace_, static_cast<jlong>(nanos));
    }

    bool present(const hnr::GraphicsFrame& frame) override {
        if (!streamed_) return true;
        const auto size = static_cast<jsize>(hnr::kFrameMetadataInts + size_t(frame.width) * frame.height);
        const auto data = env_->NewIntArray(size);
        if (!data) return false;
        deliver_frame(env_, data, frame, software_);
        const bool accepted = !env_->ExceptionCheck() &&
            env_->CallBooleanMethod(signals_, frame_, data) == JNI_TRUE;
        env_->DeleteLocalRef(data);
        return accepted;
    }

    bool audio(const hnr::PcmBlock& samples, unsigned rate, unsigned channels) override {
        if (!streamed_) return false;
        static_assert(sizeof(jshort) == sizeof(int16_t));
        const auto size = static_cast<jsize>(samples.size());
        const auto data = env_->NewShortArray(size);
        if (!data) return false;
        env_->SetShortArrayRegion(data, 0, size, reinterpret_cast<const jshort*>(samples.data()));
        const bool accepted = !env_->ExceptionCheck() &&
            env_->CallBooleanMethod(signals_, audio_, data, static_cast<jint>(rate), static_cast<jint>(channels)) == JNI_TRUE;
        env_->DeleteLocalRef(data);
        return accepted;
    }

    uint64_t audio_played_frames() override {
        if (!streamed_ || env_->ExceptionCheck()) return 0;
        const auto frames = env_->CallLongMethod(signals_, played_);
        return frames < 0 ? 0 : static_cast<uint64_t>(frames);
    }

    bool read_volume(uint64_t key, std::vector<uint8_t>& image) override {
        if (env_->ExceptionCheck()) return false;
        const auto data = static_cast<jbyteArray>(env_->CallObjectMethod(signals_, read_volume_, static_cast<jlong>(key)));
        if (!data || env_->ExceptionCheck()) return false;
        const auto size = static_cast<size_t>(env_->GetArrayLength(data));
        if (size > hnr::kVolumeImageLimit) {
            env_->DeleteLocalRef(data);
            return false;
        }
        image.resize(size);
        if (size) env_->GetByteArrayRegion(data, 0, static_cast<jsize>(size), reinterpret_cast<jbyte*>(image.data()));
        env_->DeleteLocalRef(data);
        return !env_->ExceptionCheck();
    }

    bool commit_volume(uint64_t key, const std::vector<uint8_t>& image) override {
        if (image.size() > hnr::kVolumeImageLimit || env_->ExceptionCheck()) return false;
        const auto size = static_cast<jsize>(image.size());
        const auto data = env_->NewByteArray(size);
        if (!data) return false;
        env_->SetByteArrayRegion(data, 0, size, reinterpret_cast<const jbyte*>(image.data()));
        const bool committed = !env_->ExceptionCheck() && env_->CallBooleanMethod(signals_, write_volume_, static_cast<jlong>(key), data) == JNI_TRUE;
        env_->DeleteLocalRef(data);
        return committed;
    }

private:
    JNIEnv* env_;
    jobject signals_;
    bool streamed_, software_;
    jmethodID stopped_ = nullptr, input_ = nullptr, pace_ = nullptr, frame_ = nullptr, audio_ = nullptr, played_ = nullptr;
    jmethodID wait_button_ = nullptr;
    jmethodID read_volume_ = nullptr, write_volume_ = nullptr;
};
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_hnr_experimental_NativeRuntime_runNro(JNIEnv* env, jclass, jbyteArray input, jbyteArray output,
                                              jintArray frame_output, jboolean allow_native,
                                              jobject signals, jboolean streamed, jboolean software) {
    if (env->GetArrayLength(output) < static_cast<jsize>(hnr::kDebugLimit)) {
        return -static_cast<jlong>(hnr::Fault::debug_quota);
    }
    const auto frame_size = hnr::kFrameMetadataInts + hnr::kFramePixelsMax;
    if (env->GetArrayLength(frame_output) < static_cast<jsize>(frame_size)) {
        return -static_cast<jlong>(hnr::Fault::guest_memory);
    }

#if defined(__aarch64__)
    auto engine = allow_native == JNI_TRUE ? hnr::Engine::arm64 : hnr::Engine::interpreter;
#else
    auto engine = hnr::Engine::interpreter;
#if !defined(HNR_ENABLE_COMPAT_CPU)
    (void)allow_native;
#endif
#endif
    JniSession session(env, signals, streamed == JNI_TRUE, software == JNI_TRUE);
    if (!session.valid()) return -static_cast<jlong>(hnr::Fault::guest_memory);

    hnr::SessionResult result;
    try {
        std::vector<uint8_t> bytes;
        auto fault = read_image(env, input, bytes);
        if (fault == hnr::Fault::none) {
#if defined(HNR_ENABLE_COMPAT_CPU)
            if (allow_native != JNI_TRUE && hnr::inspect_nro(bytes.data(), bytes.size()) != hnr::Fault::none) {
                engine = hnr::Engine::compatibility;
            }
#endif
            fault = hnr::run_nro(bytes.data(), bytes.size(), engine, result, 0, &session);
        }
        if (fault != hnr::Fault::none) {
            if (!result.diagnostic.empty()) {
                const jsize size = static_cast<jsize>(std::min(result.diagnostic.size(), hnr::kDebugLimit));
                env->SetByteArrayRegion(output, 0, size, reinterpret_cast<const jbyte*>(result.diagnostic.data()));
            }
            return -static_cast<jlong>(fault);
        }
        if (result.frame && streamed != JNI_TRUE) deliver_frame(env, frame_output, *result.frame, software == JNI_TRUE);
    } catch (const std::bad_alloc&) {
        return -static_cast<jlong>(hnr::Fault::map);
    }
    if (env->ExceptionCheck()) return 0;
    const auto length = static_cast<jsize>(result.debug_output.size());
    if (length != 0) {
        env->SetByteArrayRegion(output, 0, length, reinterpret_cast<const jbyte*>(result.debug_output.data()));
        if (env->ExceptionCheck()) return 0;
    }
    const jlong native_bit = engine == hnr::Engine::arm64 ? jlong{1} << 32 : 0;
    const jlong compat_bit = engine == hnr::Engine::compatibility ? jlong{1} << 45 : 0;
    return compat_bit | (static_cast<jlong>(length) << 33) | native_bit | result.exit_value;
}

extern "C" JNIEXPORT jint JNICALL
Java_org_hnr_experimental_NativeRuntime_inspectNro(JNIEnv* env, jclass, jbyteArray input) {
    try {
        std::vector<uint8_t> bytes;
        auto fault = read_image(env, input, bytes);
        if (fault == hnr::Fault::none) {
            fault = hnr::inspect_nro(bytes.data(), bytes.size());
#if defined(HNR_ENABLE_COMPAT_CPU)
            if (fault != hnr::Fault::none) fault = hnr::inspect_compat_nro(bytes.data(), bytes.size());
#endif
        }
        return static_cast<jint>(fault);
    } catch (const std::bad_alloc&) {
        return static_cast<jint>(hnr::Fault::map);
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_NativeRuntime_faultName(JNIEnv* env, jclass, jint index) {
    return env->NewStringUTF(hnr::fault_name(static_cast<hnr::Fault>(index)));
}

#if defined(HNR_ENABLE_COMPAT_CPU)
#include "menu_session.hpp"
#include "nvn.hpp"
#include <sys/mman.h>
#include <fstream>
#include <cstring>
namespace {
class AndroidMenu final : public hnr::MenuSession {
    JNIEnv* env_;
    jobject sink_;
    jmethodID present_;
    std::unique_ptr<hnr::SurfaceDecoder> decoder_;
public:
    void decode_surface(const uint8_t* tiled) override {
        if (!display_route) decoder_ = hnr::make_surface_decoder();
        const auto* pixels = decoder_ ? decoder_->decode(tiled) : nullptr;
        if (!pixels) {
            decoder_.reset();
            if (display_route != 3) display_route = 2;
            return MenuSession::decode_surface(tiled);
        }
        if (!display_route) {
            MenuSession::decode_surface(tiled);
            if (std::memcmp(pixels, framebuffer.data(), framebuffer.size())) {
                display_route = 3;
                decoder_.reset();
                return;
            }
            display_route = 1;
        }
        std::memcpy(framebuffer.data(), pixels, framebuffer.size());
    }
    AndroidMenu(JNIEnv* env, jobject sink) : env_(env), sink_(sink) {
        auto cls = env->GetObjectClass(sink);
        present_ = env->GetMethodID(cls, "present", "(Ljava/nio/ByteBuffer;Ljava/lang/String;II)I");
        env->DeleteLocalRef(cls);
    }
    bool stopped() override { return env_->ExceptionCheck(); }
    int present(const std::string& path, int position, int scroll) override {
        if (loader && (path.rfind("sdmc:/switch/", 0) != 0 || !programs.count(path.substr(13)))) return -2;
        auto frame = env_->NewDirectByteBuffer(framebuffer.data(), framebuffer.size());
        if (!frame) return -1;
        auto name = env_->NewStringUTF(path.c_str());
        if (!name) return -1;
        int input = env_->CallIntMethod(sink_, present_, frame, name, position, scroll);
        env_->DeleteLocalRef(name);
        env_->DeleteLocalRef(frame);
        return input;
    }
    bool load_font() {
        for (const char* path : {"/system/fonts/Roboto-Regular.ttf", "/system/fonts/RobotoStatic-Regular.ttf",
                                 "/system/fonts/RobotoFlex-Regular.ttf", "/system/fonts/NotoSans-Regular.ttf"}) {
            std::ifstream file(path, std::ios::binary | std::ios::ate);
            if (!file) continue;
            auto size = file.tellg();
            if (size <= 0 || size > static_cast<std::streamoff>(keys_offset)) continue;
            if (file.seekg(0).read(reinterpret_cast<char*>(fonts.data()), size)) {
                font_size = static_cast<uint32_t>(size);
                return true;
            }
        }
        return false;
    }
};
}
#endif

#if defined(HNR_ENABLE_COMPAT_CPU)
// A single anonymous mapping owns the decoded image until the trial ends.
// The callback writes verified chunks directly into it. No Java image array,
// GetByteArrayElements copy, temporary file or persistent native handle.
extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_NvnProgram_replay(JNIEnv* env, jobject program, jint len) {
    if (len<=0 || len>80*1024*1024) return env->NewStringUTF("未执行 · 程序镜像大小异常");
    auto cls=env->GetObjectClass(program);
    if (!cls) return nullptr;
    auto decode=env->GetMethodID(cls,"decodeInto","(Ljava/nio/ByteBuffer;)V");
    if (!decode) return nullptr;
    auto* bytes=static_cast<uint8_t*>(mmap(nullptr,len,PROT_READ|PROT_WRITE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0));
    if (bytes==MAP_FAILED) return env->NewStringUTF("未执行 · 无法分配程序镜像内存");
    auto release=[len](uint8_t* memory){ munmap(memory,len); };
    std::unique_ptr<uint8_t,decltype(release)> image(bytes,release);
    auto buffer=env->NewDirectByteBuffer(bytes,len);
    if (!buffer) return nullptr;
    env->CallVoidMethod(program,decode,buffer);
    env->DeleteLocalRef(buffer);
    if (env->ExceptionCheck()) return nullptr;
    try {
        return env->NewStringUTF(hnr::replay_nvn(bytes,len).c_str());
    } catch (const std::bad_alloc&) {
        return env->NewStringUTF("未通过 · 验证内存不足");
    }
}

// Independent of the retail renderer and guest content. Exercise every tile,
// the padded last block row and reuse of the same recorded dispatch.
extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_RetailContent_surfaceProbe(JNIEnv* env, jclass) {
    try {
        using Display = hnr::MenuSession;
        auto decoder = hnr::make_surface_decoder();
        if (!decoder) return env->NewStringUTF("Vulkan 计算初始化失败");
        std::vector<uint32_t> pattern(Display::tiled_size / 4);
        std::vector<uint8_t> expected(Display::height * Display::pitch);
        for (const uint32_t seed : {0x71f87a15u, 0xb58af341u}) {
            for (size_t i = 0; i < pattern.size(); ++i) pattern[i] = seed + i * 2654435761u;
            const auto* data = reinterpret_cast<const uint8_t*>(pattern.data());
            const auto* result = decoder->decode(data);
            if (!result) return env->NewStringUTF("Vulkan 计算提交或同步失败");
            Display::untile(data, expected.data());
            if (std::memcmp(expected.data(), result, expected.size())) return env->NewStringUTF("像素不一致");
        }
        return env->NewStringUTF("Vulkan 与 CPU 一致");
    } catch (const std::bad_alloc&) {
        return env->NewStringUTF("测试内存不足");
    }
}
#endif

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_HbMenuView_runOriginal(JNIEnv* env, jclass, jbyteArray guest, jobjectArray names,
                                                jobjectArray images, jbyteArray keys, jobject sink) {
#if defined(HNR_ENABLE_COMPAT_CPU)
    try {
        AndroidMenu menu(env, sink);
        if (env->ExceptionCheck()) return nullptr;
        std::vector<uint8_t> bytes;
        if (read_image(env, guest, bytes) != hnr::Fault::none) return nullptr;
        auto count = env->GetArrayLength(names);
        if (count <= 0 || count > 12 || env->GetArrayLength(images) != count) return nullptr;
        for (int i = 0; i < count; ++i) {
            auto name = static_cast<jstring>(env->GetObjectArrayElement(names, i));
            const char* raw = env->GetStringUTFChars(name, nullptr);
            if (!raw) return nullptr;
            std::string key(raw);
            env->ReleaseStringUTFChars(name, raw);
            env->DeleteLocalRef(name);
            if (key.empty() || key.size() > 128 || key.find('/') != std::string::npos ||
                !hnr::Volume::valid_path("/switch/" + key) || menu.programs.count(key)) return nullptr;
            auto data = static_cast<jbyteArray>(env->GetObjectArrayElement(images, i));
            auto rc = read_image(env, data, menu.programs[key]);
            env->DeleteLocalRef(data);
            if (rc != hnr::Fault::none) return nullptr;
        }
        const auto length = env->GetArrayLength(keys);
        if (length <= 0 || static_cast<size_t>(length) > menu.fonts.size() - menu.keys_offset) return nullptr;
        env->GetByteArrayRegion(keys, 0, length, reinterpret_cast<jbyte*>(menu.fonts.data() + menu.keys_offset));
        if (env->ExceptionCheck()) return nullptr;
        menu.keys_size = length;
        if (!menu.load_font()) return env->NewStringUTF("Android font unavailable");
        hnr::SessionResult result;
        auto fault = hnr::run_nro(bytes.data(), bytes.size(), hnr::Engine::compatibility, result, 0, nullptr, &menu);
        if (env->ExceptionCheck() || fault == hnr::Fault::stopped) return nullptr;
        if (fault != hnr::Fault::none || result.exit_value || !menu.frames || !menu.activated || menu.graphics) {
            std::string message = std::string(hnr::fault_name(fault)) + " / " + result.diagnostic;
            return env->NewStringUTF(message.c_str());
        }
        const auto* path = reinterpret_cast<const char*>(menu.launch.data());
        const std::string next(path, strnlen(path, 1024));
        if (next.rfind("sdmc:/switch/", 0) != 0 || !menu.programs.count(next.substr(13)))
            return env->NewStringUTF("Invalid NextLoadPath");
        return env->NewStringUTF(next.c_str());
    } catch (const std::bad_alloc&) {
        return env->NewStringUTF("NATIVE_MAP");
    }
#else
    (void)env; (void)guest; (void)names; (void)images; (void)keys; (void)sink;
    return nullptr;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_HbMenuView_runApplication(JNIEnv* env, jclass, jbyteArray guest, jbyteArray font,
                                                   jobject signals, jint battery, jobject sink,
                                                  jint ro, jint data, jint bss, jboolean continuous) {
#if defined(HNR_ENABLE_COMPAT_CPU)
    try {
        AndroidMenu app(env,sink);
        app.loader=false;
        app.battery=battery;
        JniSession session(env,signals,false,true);
        if (!session.valid()) return nullptr;
        std::vector<uint8_t> bytes;
        if (read_image(env,guest,bytes)!=hnr::Fault::none) return nullptr;
        if (ro>0) {
            app.continuous=continuous;
            app.ro_start=ro;
            app.data_start=data;
            app.bss_size=bss;
        } else {
            if (bytes.size()!=14826066 || !font) return nullptr;
            auto length=env->GetArrayLength(font);
            if (length<=0 || static_cast<size_t>(length)>app.keys_offset) return nullptr;
            env->GetByteArrayRegion(font,0,length,reinterpret_cast<jbyte*>(app.fonts.data()));
            if(env->ExceptionCheck()) return nullptr;
            app.font_size=length;
        }
        hnr::SessionResult result;
        auto rc=hnr::run_nro(bytes.data(),bytes.size(),hnr::Engine::compatibility,result,0,&session,&app);
        if(env->ExceptionCheck()) return nullptr;
        if(rc==hnr::Fault::stopped) return env->NewStringUTF("STOPPED");
        if(rc!=hnr::Fault::none || result.exit_value || !app.activated || app.frames<(app.game()?1u:2u)) {
            auto detail=std::string(hnr::fault_name(rc))+" / "+std::to_string(result.exit_value)+" / "+result.diagnostic;
            return env->NewStringUTF(detail.c_str());
        }
        return env->NewStringUTF("EXIT");
    } catch(const std::bad_alloc&) {
        return env->NewStringUTF("NATIVE_MAP");
    }
#else
    (void)env; (void)continuous; (void)ro; (void)data; (void)bss; (void)guest; (void)font; (void)signals; (void)battery; (void)sink;
    return nullptr;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_HbMenuView_boot(JNIEnv* env,jclass,jbyteArray executable,jbyteArray menu,jobject sink) {
#if defined(HNR_ENABLE_COMPAT_CPU)
    try {
        AndroidMenu loader(env,sink);
        loader.system_entry=true;
        std::vector<uint8_t> image;
        if (read_image(env,executable,image)!=hnr::Fault::none ||
            read_image(env,menu,loader.programs["hbmenu.nro"])!=hnr::Fault::none)
            return env->NewStringUTF("NSO input");
        hnr::SessionResult result;
        auto rc=hnr::run_nro(image.data(),image.size(),hnr::Engine::compatibility,result,0,nullptr,&loader);
        if (rc!=hnr::Fault::none || !loader.handoff) {
            auto reason=std::string(hnr::fault_name(rc))+" / "+result.diagnostic;
            return env->NewStringUTF(reason.c_str());
        }
        return nullptr;
    } catch (const std::bad_alloc&) {
        return env->NewStringUTF("NATIVE_MAP");
    }
#else
    (void)executable; (void)menu; (void)sink;
    return env->NewStringUTF("NSO backend unavailable");
#endif
}
