// SPDX-License-Identifier: MIT
#define VK_USE_PLATFORM_ANDROID_KHR
#include <android/native_window_jni.h>
#include <android/log.h>
#include <vulkan/vulkan.h>
#include <dlfcn.h>
#include <dirent.h>
#include <atomic>
#include <array>
#include <memory>
#include <string>
#include <vector>
#include <cstdlib>
#include <unistd.h>

namespace {
struct Host {
    JavaVM* vm{};
    jclass owner{};
    jmethodID report{}, prompt{};
    ANativeWindow* window{};
    std::atomic<bool> detached{false};
    std::atomic<bool> paused{false};
};
// The retail Activity runs a single title in a dedicated process. CLR worker
// threads can still deliver exceptions after Main returns, until process exit.
Host host;
using Init = int(*)(const char*, const char*, int, const char**, const char**, void**, unsigned*);
using Execute = int(*)(void*, unsigned, int, const char**, const char*, unsigned*);
struct Text {
    JNIEnv* env;
    jstring ref;
    const char* value;
    Text(JNIEnv* e, jstring s): env(e), ref(s), value(e->GetStringUTFChars(s,nullptr)) {}
    ~Text() { if (value) env->ReleaseStringUTFChars(ref,value); }
};
}

extern "C" __attribute__((visibility("default")))
int hnr_report(int kind, long long number, const char* text) {
    auto* vm=host.vm;
    JNIEnv* env=nullptr;
    if (!vm || host.detached.load()) return -1;
    bool attach = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK;
    if (attach && vm->AttachCurrentThread(&env,nullptr) != JNI_OK) return -1;
    // Periodic and per-frame callbacks carry only a counter.
    bool numeric=kind==3 || kind==4 || kind==6 || kind==8;
    jstring msg=numeric?nullptr:env->NewStringUTF(text ? text : "");
    if (numeric || msg) {
        env->CallStaticVoidMethod(host.owner,host.report,jint(kind),jlong(number),msg);
        if (msg) env->DeleteLocalRef(msg);
    }
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        host.detached.store(true);
    }
    if (attach) vm->DetachCurrentThread();
    return host.detached ? -1 : 0;
}

// Called by the guest applet thread, never the Android UI thread. The JSON
// request is ASCII-escaped. Return UTF-16 directly, preserving surrogate pairs.
extern "C" __attribute__((visibility("default")))
int hnr_dialog(const char* request, uint16_t* answer, int capacity) {
    if (!host.vm || host.detached.load() || !answer || !request || capacity<1) return -2;
    JNIEnv* env=nullptr;
    bool attach=host.vm->GetEnv(reinterpret_cast<void**>(&env),JNI_VERSION_1_6)!=JNI_OK;
    if (attach && host.vm->AttachCurrentThread(&env,nullptr)!=JNI_OK) return -2;
    int result=-1;
    jstring body=env->NewStringUTF(request);
    if (body) {
        auto reply=static_cast<jstring>(env->CallStaticObjectMethod(host.owner,host.prompt,body));
        env->DeleteLocalRef(body);
        if (reply && !env->ExceptionCheck()) {
            jsize n=env->GetStringLength(reply);
            if (n<=capacity) {
                env->GetStringRegion(reply,0,n,answer);
                result=n;
            } else result=-2;
            env->DeleteLocalRef(reply);
        }
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        result=-2;
    }
    if (attach) host.vm->DetachCurrentThread();
    return result;
}

extern "C" __attribute__((visibility("default")))
uint64_t hnr_surface(VkInstance instance) {
    if (!instance || !host.window || host.detached.load()) return 0;
    VkSurfaceKHR surface{};
    VkAndroidSurfaceCreateInfoKHR info{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR,
        nullptr, 0, host.window};
    auto result=vkCreateAndroidSurfaceKHR(instance,&info,nullptr,&surface);
    if (result!=VK_SUCCESS) {
        hnr_report(0,0,("vkCreateAndroidSurfaceKHR · "+std::to_string(result)).c_str());
        return 0;
    }
    return reinterpret_cast<uintptr_t>(surface);
}

extern bool hnr_pad_state(int* values);
extern "C" JNIEXPORT void JNICALL
Java_org_hnr_experimental_RetailActivity_pauseGuest(JNIEnv*, jclass, jboolean paused) {
    host.paused.store(paused==JNI_TRUE);
}
extern "C" __attribute__((visibility("default")))
int hnr_paused() { return host.paused.load() ? 1 : 0; }

extern "C" __attribute__((visibility("default")))
int hnr_input(int* values) {
    return host.detached.load() || hnr_pad_state(values) ? 1 : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_org_hnr_experimental_PhoneRuntime_run(JNIEnv* env,jclass type,jobject view,jstring root,
        jstring game,jstring shared,jstring modules,jstring libs,jstring timeZone) {
    if (host.vm || !view) return -1;
    Text data(env,root), path(env,game), system(env,shared), clr(env,modules), native(env,libs), zone(env,timeZone);
    if (env->ExceptionCheck()) return -2;
    std::unique_ptr<ANativeWindow,decltype(&ANativeWindow_release)> window(
        ANativeWindow_fromSurface(env,view),ANativeWindow_release);
    if (!window) return -3;
    host.report=env->GetStaticMethodID(type,"event","(IJLjava/lang/String;)V");
    if (!host.report) return -4;
    host.prompt=env->GetStaticMethodID(type,"prompt","(Ljava/lang/String;)Ljava/lang/String;");
    if (!host.prompt) return -4;
    host.owner=static_cast<jclass>(env->NewGlobalRef(type));
    if (!host.owner || env->GetJavaVM(&host.vm)!=JNI_OK) return -5;
    host.window=window.get();
    const std::string dir=clr.value, so=native.value;
    auto* runtime=dlopen("libcoreclr.so",RTLD_NOW | RTLD_LOCAL);
    if (!runtime) return -6;
    auto init=reinterpret_cast<Init>(dlsym(runtime,"coreclr_initialize"));
    auto execute=reinterpret_cast<Execute>(dlsym(runtime,"coreclr_execute_assembly"));
    if (!init || !execute) return -7;
    std::string tpa;
    DIR* files=opendir(dir.c_str());
    if (!files) return -8;
    while (auto* e=readdir(files)) {
        std::string name=e->d_name;
        if (name.size()>4 && name.compare(name.size()-4,4,".dll")==0)
            tpa+=dir+"/"+name+":";
    }
    closedir(files);
    if (tpa.empty()) return -9;
    std::string assembly=dir+"/Phone.dll";
    std::string paths=so+":"+dir;
    const char* keys[]={"TRUSTED_PLATFORM_ASSEMBLIES","APP_PATHS","APP_NI_PATHS",
        "NATIVE_DLL_SEARCH_DIRECTORIES","APP_CONTEXT_BASE_DIRECTORY",
        "System.Globalization.Invariant","System.Globalization.PredefinedCulturesOnly",
        "System.Runtime.Serialization.EnableUnsafeBinaryFormatterSerialization"};
    const char* values[]={tpa.c_str(),dir.c_str(),dir.c_str(),paths.c_str(),dir.c_str(),
        "true","false","false"};
    setenv("HOME",data.value,1);
    setenv("TMPDIR",data.value,1);
    setenv("DOTNET_ROOT",dir.c_str(),1);
    setenv("DOTNET_EnableDiagnostics","0",1);
    // Bound the managed heap separately from guest physical RAM and Vulkan.
    setenv("DOTNET_GCHeapHardLimit","30000000",1);
    setenv("DOTNET_GCConserveMemory","6",1);
    setenv("DOTNET_GCgen0size","1000000",1);
    setenv("DOTNET_TieredCompilation","1",1);
    setenv("DOTNET_TieredPGO","1",1);
    void* handle=nullptr;
    unsigned domain=0,code=0;
    hnr_report(0,0,"启动 Android 本地运行库");
    int result=init(assembly.c_str(),"HNR",int(std::size(keys)),keys,values,&handle,&domain);
    if (result<0) return result;
    std::string width=std::to_string(ANativeWindow_getWidth(window.get()));
    std::string height=std::to_string(ANativeWindow_getHeight(window.get()));
    const char* args[]={data.value,path.value,system.value,width.c_str(),height.c_str(),zone.value};
    result=execute(handle,domain,int(std::size(args)),args,assembly.c_str(),&code);
    host.detached.store(true);
    return result<0 ? result : static_cast<int>(code);
}
