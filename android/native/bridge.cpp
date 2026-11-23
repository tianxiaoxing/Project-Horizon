// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <jni.h>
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

void deliver_frame(JNIEnv* env, jintArray target, const hnr::GraphicsFrame& frame) {
    std::vector<uint32_t> pixels;
    const bool vulkan = hnr::render_vulkan(frame, pixels);
    if (!vulkan) pixels = hnr::render_software(frame);
    const jint metadata[] = { static_cast<jint>(frame.width), static_cast<jint>(frame.height), vulkan ? 1 : 2 };
    env->SetIntArrayRegion(target, 0, hnr::kFrameMetadataInts, metadata);
    if (!env->ExceptionCheck()) {
        static_assert(sizeof(jint) == sizeof(uint32_t));
        env->SetIntArrayRegion(target, hnr::kFrameMetadataInts, static_cast<jsize>(pixels.size()),
                               reinterpret_cast<const jint*>(pixels.data()));
    }
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_hnr_experimental_NativeRuntime_runNro(JNIEnv* env, jclass, jbyteArray input, jbyteArray output,
                                              jintArray frame_output, jboolean allow_native, jint buttons) {
    if (env->GetArrayLength(output) < static_cast<jsize>(hnr::kDebugLimit)) {
        return -static_cast<jlong>(hnr::Fault::debug_quota);
    }
    const auto frame_size = hnr::kFrameMetadataInts + hnr::kFramePixelsMax;
    if (env->GetArrayLength(frame_output) < static_cast<jsize>(frame_size)) {
        return -static_cast<jlong>(hnr::Fault::guest_memory);
    }

#if defined(__aarch64__)
    const auto engine = allow_native == JNI_TRUE ? hnr::Engine::arm64 : hnr::Engine::interpreter;
#else
    (void)allow_native;
    constexpr auto engine = hnr::Engine::interpreter;
#endif
    const jlong native_bit = engine == hnr::Engine::arm64 ? jlong{1} << 32 : 0;

    hnr::SessionResult result;
    try {
        std::vector<uint8_t> bytes;
        auto fault = read_image(env, input, bytes);
        if (fault == hnr::Fault::none) {
            fault = hnr::run_nro(bytes.data(), bytes.size(), engine, result, static_cast<uint32_t>(buttons));
        }
        if (fault != hnr::Fault::none) return -static_cast<jlong>(fault);
        if (result.frame) deliver_frame(env, frame_output, *result.frame);
    } catch (const std::bad_alloc&) {
        return -static_cast<jlong>(hnr::Fault::map);
    }
    if (env->ExceptionCheck()) return 0;
    const auto length = static_cast<jsize>(result.debug_output.size());
    if (length != 0) {
        env->SetByteArrayRegion(output, 0, length, reinterpret_cast<const jbyte*>(result.debug_output.data()));
        if (env->ExceptionCheck()) return 0;
    }
    return (static_cast<jlong>(length) << 33) | native_bit | result.exit_value;
}

extern "C" JNIEXPORT jint JNICALL
Java_org_hnr_experimental_NativeRuntime_inspectNro(JNIEnv* env, jclass, jbyteArray input) {
    try {
        std::vector<uint8_t> bytes;
        auto fault = read_image(env, input, bytes);
        if (fault == hnr::Fault::none) fault = hnr::inspect_nro(bytes.data(), bytes.size());
        return static_cast<jint>(fault);
    } catch (const std::bad_alloc&) {
        return static_cast<jint>(hnr::Fault::map);
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_NativeRuntime_faultName(JNIEnv* env, jclass, jint index) {
    return env->NewStringUTF(hnr::fault_name(static_cast<hnr::Fault>(index)));
}
