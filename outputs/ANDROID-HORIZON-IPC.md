# HNR 0.5 · Horizon IPC 首条路径

同一个 APK 内有两个可分别启动的 NRO。原调试样本行为沿用 0.4.1。新 IPC 样本使用 SVC 0x1F 连接 sm:，通过 SVC 0x22 在页对齐的客体缓冲区发送 HIPC/CMIF RegisterClient 和 GetService，读取回复中的 set 句柄，再发送 set 命令 0，得到 HNR 的固定来宾语言 en-US。最后关闭两个句柄，并验证再次关闭已释放的 set 句柄返回 InvalidHandle。样本从实际回复及错误码计算退出值 42。

客体 .data 每次运行复制，BSS 清零。请求必须使用完整的可写 4 KiB 客体页，客体地址不作为 Android 地址直接访问。ARM64 后端原生执行受限算术，LDR 和 SVC 在宿主检查、分发。会话句柄随运行销毁，同一次运行内不复用关闭过的编号。

本阶段只支持有限的非域 CMIF 请求及注册需要的 PID 标记。通用 TLS 消息缓冲区和 SVC 0x21、TIPC、任意描述符、域对象、完整服务库和常规 libnx 启动均未实现。语言值是 HNR 的固定客体设置。

ABI 参考 [libnx HIPC](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/sf/hipc.h)、[CMIF](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/sf/cmif.h)、[SM](https://github.com/switchbrew/libnx/blob/master/nx/source/services/sm.c) 及 [set 服务](https://github.com/switchbrew/libnx/blob/master/nx/source/services/set.c)。实现与验证样本为 HNR 源码，未引入上游代码。

## 运行证据

- Windows 构建通过，两种 ABI 的 16 KiB 对齐和 APK v2/v3 签名均通过。
- ARM64 QEMU 运行同一 C++ 核心。原生与受限解释执行均通过日志回归、IPC 回复、重复运行隔离、已关闭句柄和错误注册请求检查。
- Android x86_64 模拟器安装签名 APK，通过独立的 Android Instrumentation 调用应用入口，两个样本分别返回调试消息和 en-US，退出结果均为 42。界面自动操作未取得稳定结果。本次验证覆盖 APK 内的 Kotlin/JNI 路径。
- OPPO Pad 3 Pro 上的真机验收记录属于 0.4.1。0.5 尚未在 OPPO 上安装或复验。

APK 以 `pwsh -NoProfile -File android/Build.ps1` 构建。模拟器后台测试先运行 `pwsh -NoProfile -File android/tests/Build-Instrumentation.ps1`，再运行 `pwsh -NoProfile -File android/Smoke-Emulator.ps1 -RuntimeOnly`。ARM64 测试使用 NDK r28c 的 `clang++ --target=aarch64-linux-android26 -std=c++17 -O2 -static -Iandroid/native android/native/runtime.cpp android/native/hipc.cpp android/tests/NativeSmoke.cpp -o work/android-build/ipc-smoke`，通过 `qemu-aarch64-static` 运行该二进制并依次传入构建出的两个 NRO，即 native-exit.nro 和 native-ipc.nro。
