# HNR 0.6 · Homebrew 执行基础

0.6 增加客体栈、线程局部存储（TLS）、字节/半字/字/双字的受限 LDR/STR、B/BL/RET、CBZ/CBNZ，以及动态执行步数上限。调用返回地址是客体地址。宿主负责检查并执行涉及客体内存、分支、栈或系统调用的操作。经过验证的寄存器算术仍由 ARM64 处理器执行，x86_64 使用 C++ 解释同一指令子集。

新样本从 TPIDRRO_EL0 取得客体 TLS，用子程序和循环构造 HIPC/CMIF 请求，通过 SVC 0x21 发送。样本查询 sm: 指针缓冲区容量、注册并打开 set、读取固定客体语言 en-US、发送 CMIF Close 并关闭句柄。原 0.4 调试样本和 0.5 用户缓冲区 IPC 样本也随包提供。

ABI 对照 [libnx TLS](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/arm/tls.h) 和 [服务传输](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/sf/service.h)。当前兼容范围仍限内置样本。通用 libnx 启动、MOD0 重定位、更多常见指令与系统服务、图形和音频尚未完成。没有改写 Project Horizon 或连接平板。

## 集中验证

- ARM64 QEMU 执行同一 C++ 核心。三个样本在 ARM64 算术路径和解释路径均通过，自跳循环达到预算时停止，越界栈操作被拒绝。
- Android x86_64 模拟器安装签名 APK，后台 Instrumentation 依次调用三个样本。调试样本输出原消息，两个 IPC 样本输出 en-US，三个退出值均为 42。
- APK 含 arm64-v8a 与 x86_64；APK 签名和 16 KiB 对齐通过。0.6 未安排真机验收。

构建使用 `pwsh -NoProfile -File android/Build.ps1`。模拟器验证先运行 `android/tests/Build-Instrumentation.ps1`，再运行 `android/Smoke-Emulator.ps1 -RuntimeOnly`。ARM64 验证仍按 [0.5 的编译方法](ANDROID-HORIZON-IPC.md)，在运行 NativeSmoke 时增加第三个参数 native-tls.nro，测试记录见 android-homebrew-core-arm64.txt。
