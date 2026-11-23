# HNR 0.4 · Horizon 调试输出

0.4 增加了 `svcOutputDebugString`（SVC `0x27`）的受限宿主实现。内置 NRO 将只读段中的消息地址和字节数传给系统调用。HNR 解析并校验客体地址，读取消息，向 X0 写入成功结果，然后恢复寄存器并继续执行。完成时 Android 记录 `guest_debug` 和 `exited` 两个事件。

ARM64 后端将代码拆成由系统调用分隔的片段，每段执行前后恢复和保存 X0–X7。通过 ADR 产生的地址保留在客体地址空间，系统调用在宿主 C++ 层分发。映射始终先写入，再切换为只读可执行，结束后释放。客体的 SVC 指令不进入宿主内核。受限模式允许每次运行最多 8 次调试调用、总输出 1024 字节。地址越界或超额返回 HNR 会话错误，普通 libnx 运行时语义仍待移植。

- 原创样本从客体传出 `Horizon SVC reached HNR`。X2 在调试调用前存 19，调用后继续加 23，最后退出时 HNR 记录 X0 为 42。
- 桌面构建产生 arm64-v8a 和 x86_64 签名 APK，签名和 16 KiB 对齐检查通过。
- ARM64 QEMU 和同一二进制中的 C++ 解释路径均验证消息、跨调用寄存器及退出值。未知调用、错误客体地址、过量输出均被拒绝。
- Android API 35 x86_64 模拟器成功安装并打开签名 APK。应用先显示 "guest_debug"，随后显示 "cpp-interpreter:42"。
- OPPO 上已经由用户确认 0.3 内置算术样本成功。0.4 的系统调用路径尚未在该设备上复验。

构建命令为 `pwsh -NoProfile -File android/Build.ps1`。按照 [0.3 构建记录](ANDROID-NATIVE-PILOT.md) 准备工具并编译 ARM64 验证程序。0.4 的模拟器命令仍为 `pwsh -NoProfile -File android/Smoke-Emulator.ps1`，使用 HNR 独立 ADB 端口 15039。

上游参考为 [libnx SVC 声明](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/kernel/svc.h)。本次未引入上游源码。线程、TLS、常规 libnx 启动、IPC 和 NVN → Vulkan 尚未实现，后续接入原项目仍以独立接口提案为边界。
