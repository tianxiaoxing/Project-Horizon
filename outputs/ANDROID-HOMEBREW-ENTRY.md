# HNR 0.12 · Homebrew 启动和返回

HNR 在进入 NRO 前为客体创建只读配置。入口的 X0 指向 24 字节一个的 Homebrew ConfigEntry 数组，X1 为 -1。数组提供当前进程和主线程的伪句柄、合成命令行 `hnr:/program.nro`、可用 SVC 位图、无 Applet 模式与装载器说明。每次运行独立初始化。启动参数和客体寄存器使用虚拟地址。 [hbloader 入口](https://github.com/switchbrew/nx-hbloader/blob/master/source/main.c) · [libnx 启动配置](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/runtime/env.h)

客体可以通过 `RET` 或 `BR` 返回到虚拟装载器返回地址。运行时将 X0 作为退出值，沿用现有的退出、停止与日志通道。间接跳转只能到已验证的程序指令或该返回地址。新增的 X8–X15 寄存器允许标准 Clang 生成的受限整数代码运行。ARM64 的宿主寄存器指针占用 X16，客体指令不能引用该寄存器。

`native-boot.nro` 包含原创汇编入口和 NDK Clang 编译的 freestanding C 函数。编译时检查 C 的代码段无需链接重定位。样本验证入口、配置、伪句柄、参数和 SVC 位图，使用 SVC 0x27 输出装载器说明，并通过返回地址退出。样本完整源码位于 `samples/`。

此版覆盖 Homebrew 装载器 ABI 的一个子集。常规 libnx 初始化仍受指令、线程、文件系统服务与其他 SVC 覆盖限制。HNR 的 Vulkan 路径已验证自有图形协议，标准 NVN 和 OPPO 平板上的音频、Adreno 与手柄验证仍待完成。上一版的标准音频 AutoSelect 与播放完成事件见 [音频事件记录](ANDROID-AUDIO-EVENTS.md)。

## 重现

在 HNR 仓库运行 `android/Build.ps1` 构建双 ABI 签名 APK。运行 `android/tests/Build-Instrumentation.ps1` 和 `android/Smoke-Emulator.ps1 -Full` 可验证模拟器中的导入、执行和界面。ARM64 自动验证在 [0.11 验证顺序](ANDROID-AUDIO-EVENTS.md) 末尾追加 `native-boot.nro`。

## 验证结果

- ARM64 QEMU 在原生算术和解释路径中均返回 42。对启动块写入或跳转进入该块的尝试均被拒绝。X16 保留验证通过。
- Android 模拟器验证了内置启动样本和导入后重开运行的样本，两者都输出 `HNR Homebrew loader` 并返回 42。同一轮验证也覆盖实际 AudioTrack 播放进度、Vulkan 位图和会话停止。
- 双 ABI 签名 APK 的 16 KiB 对齐与签名通过验证。隔离缓存中的 Gradle Debug 离线构建通过。日志见本目录的 `android-homebrew-entry-*.txt`。
