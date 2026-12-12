// SPDX-License-Identifier: MIT
// The pinned ARM64 library already exports the public Zstandard streaming ABI.
// Resolve it in the isolated game process. No Java heap pointers across calls.
#include <dlfcn.h>
#include <jni.h>
#include <cstddef>
#include <cstdint>

namespace {
struct In { const void* src; size_t size, pos; };
struct Out { void* dst; size_t size, pos; };
struct Decoder {
    void* lib = dlopen("libhnr_suyu.so", RTLD_NOW | RTLD_LOCAL);
    template<class T> T symbol(const char* name) {
        return lib ? reinterpret_cast<T>(dlsym(lib, name)) : nullptr;
    }
    using Create = void* (*)();
    using Command = size_t (*)(void*);
    using Step = size_t (*)(void*,Out*,In*);
    using Error = unsigned (*)(size_t);
    Create create = symbol<Create>("ZSTD_createDStream");
    Command init = symbol<Command>("ZSTD_initDStream");
    Command destroy = symbol<Command>("ZSTD_freeDStream");
    Step decode = symbol<Step>("ZSTD_decompressStream");
    Error error = symbol<Error>("ZSTD_isError");
};
Decoder& codec() { static Decoder z; return z; }
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_hnr_experimental_Nsz_openZstd(JNIEnv*, jclass) {
    auto& z=codec();
    if (!z.create || !z.init || !z.destroy || !z.decode || !z.error) return 0;
    void* ctx=z.create();
    if (!ctx) return 0;
    if (z.error(z.init(ctx))) { z.destroy(ctx); return 0; }
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_org_hnr_experimental_Nsz_closeZstd(JNIEnv*, jclass, jlong handle) {
    if (handle) codec().destroy(reinterpret_cast<void*>(handle));
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_hnr_experimental_Nsz_decode(JNIEnv* env, jclass, jlong handle, jobject input,
                                    jint offset, jint count, jobject output) {
    if (!handle || !input || !output || offset<0 || count<0 ||
        env->GetDirectBufferCapacity(input)<static_cast<jlong>(offset)+count) return -1;
    auto* src=static_cast<const uint8_t*>(env->GetDirectBufferAddress(input));
    void* dst=env->GetDirectBufferAddress(output);
    jlong cap=env->GetDirectBufferCapacity(output);
    if (!src || !dst || cap<=0 || cap>INT32_MAX) return -1;
    In in{src+offset,static_cast<size_t>(count),0};
    Out out{dst,static_cast<size_t>(cap),0};
    auto& z=codec();
    size_t more=z.decode(reinterpret_cast<void*>(handle),&out,&in);
    if (z.error(more)) return -1;
    return static_cast<jlong>((more==0 ? 1ULL<<62 : 0) | (in.pos<<32) | out.pos);
}
