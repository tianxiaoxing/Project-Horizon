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
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_hnr_experimental_NativeRuntime_runNro(JNIEnv* env, jclass, jbyteArray input, jbyteArray output,
                                              jboolean allow_native) {
    if (env->GetArrayLength(output) < static_cast<jsize>(hnr::kDebugLimit)) {
        return -static_cast<jlong>(hnr::Fault::debug_quota);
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
        if (fault == hnr::Fault::none) fault = hnr::run_nro(bytes.data(), bytes.size(), engine, result);
        if (fault != hnr::Fault::none) return -static_cast<jlong>(fault);
    } catch (const std::bad_alloc&) {
        return -static_cast<jlong>(hnr::Fault::map);
    }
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
