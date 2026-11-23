// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <jni.h>
#include <vector>

extern "C" JNIEXPORT jlong JNICALL
Java_org_hnr_experimental_NativeRuntime_runExitNro(JNIEnv* env, jclass, jbyteArray input) {
    auto size = env->GetArrayLength(input);
    if (size < 0x80 || size > 16 * 1024 * 1024) return -static_cast<jlong>(hnr::Fault::image);
    std::vector<uint8_t> bytes(static_cast<size_t>(size));
    env->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(bytes.data()));
    if (env->ExceptionCheck()) return 0;
    hnr::ExitPlan plan;
    auto fault = hnr::compile_exit_plan(bytes.data(), bytes.size(), plan);
    if (fault != hnr::Fault::none) return -static_cast<jlong>(fault);
#if defined(__aarch64__)
    uint32_t code = 0;
    fault = hnr::execute_exit_plan_arm64(plan, code);
    if (fault != hnr::Fault::none) return -static_cast<jlong>(fault);
    return (jlong{1} << 32) | code;
#else
    return hnr::interpret_exit_plan(plan);
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_hnr_experimental_NativeRuntime_faultName(JNIEnv* env, jclass, jint index) {
    return env->NewStringUTF(hnr::fault_name(static_cast<hnr::Fault>(index)));
}
