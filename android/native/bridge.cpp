// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <jni.h>
#include <vector>

extern "C" JNIEXPORT jlong JNICALL
Java_org_hnr_experimental_NativeRuntime_runNro(JNIEnv* env, jclass, jbyteArray input, jbyteArray output) {
    const auto size = env->GetArrayLength(input);
    if (size < 0x80 || size > 16 * 1024 * 1024) return -static_cast<jlong>(hnr::Fault::image);
    if (env->GetArrayLength(output) < static_cast<jsize>(hnr::kDebugLimit)) {
        return -static_cast<jlong>(hnr::Fault::debug_quota);
    }
    std::vector<uint8_t> bytes(static_cast<size_t>(size));
    env->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(bytes.data()));
    if (env->ExceptionCheck()) return 0;

#if defined(__aarch64__)
    constexpr auto engine = hnr::Engine::arm64;
    constexpr jlong native_bit = jlong{1} << 32;
#else
    constexpr auto engine = hnr::Engine::interpreter;
    constexpr jlong native_bit = 0;
#endif

    hnr::SessionResult result;
    const auto fault = hnr::run_nro(bytes.data(), bytes.size(), engine, result);
    if (fault != hnr::Fault::none) return -static_cast<jlong>(fault);
    const auto length = static_cast<jsize>(result.debug_output.size());
    if (length != 0) {
        env->SetByteArrayRegion(output, 0, length, reinterpret_cast<const jbyte*>(result.debug_output.data()));
        if (env->ExceptionCheck()) return 0;
    }
    // Exit snapshot in bits 0–31, execution mode in bit 32, output length above it.
    return (static_cast<jlong>(length) << 33) | native_bit | result.exit_value;
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_NativeRuntime_faultName(JNIEnv* env, jclass, jint index) {
    return env->NewStringUTF(hnr::fault_name(static_cast<hnr::Fault>(index)));
}
