# HNR 0.3 · Android 原生运行切片

独立应用 `org.hnr.experimental` 由 Kotlin 通过 JNI 调用 C++ 运行核心。CMake/NDK 编译 arm64-v8a 和 x86_64 版本，Gradle 8.13 和独立 Windows 打包脚本均可构建。APK 保留了 0.2 的程序导入、样本切换、存档和像素画面。原生实验入口只读取随 APK 打包的原创 `native-exit.nro`。

## 实际验证

| 层级 | 结果 |
| --- | --- |
| 独立 Android 构建 | APK 签名 v2/v3 通过，两套 ABI 均在包内，ELF LOAD 段与 APK 对齐检查通过 16 KiB |
| Gradle | `assembleDebug` 完成 Kotlin、Java、两个 ABI 的 CMake 构建和打包 |
| Android API 35 x86_64 模拟器 | 成功安装并打开签名 APK，应用内点击样本，Kotlin → JNI → C++ 实际执行 NRO，日志记录 `cpp-interpreter:42` |
| ARM64 指令验证 | 使用 NDK 构建同一 C++ 核心，在 Windows 的 Linux 子系统通过 QEMU 用户态执行。代码由 RW 切换到 RX，运行返回 42。替换后的未知 SVC 在执行前被拒绝 |
| OPPO Pad 3 Pro | APK 安装、Android ARM64 真机 NCE、Adreno 750、输入和音频待一次集中设备验收 |

42 是 HNR 日志记录的客体 X0 值。Horizon 的 `svcExitProcess` 本身没有退出码参数。原生路径可执行受限的 X0–X7 算术代码。NRO0 入口和 MOD0 标记均经读取校验，未实现常规 libnx 初始化、任意 NRO 的原生导入、完整的地址映射或重定位。当前 x86_64 执行是有限指令解释，ARM64 指令测试由 QEMU 提供，尚未取得 OPPO 的 NCE 结果。初步图形能力来自 0.2 的 Android Bitmap 路径，NVN 到 Vulkan、Horizon IPC、线程和实体手柄尚未完成。

## 重建

1. 按 [0.2 工具说明](ANDROID-RESEARCH.md) 安装 HNR 工作目录内的 JDK、Android 平台和 Build Tools。
2. 运行 `pwsh -NoProfile -File android/Setup-Native.ps1 -WithGradle` 准备并校验固定版本的 NDK、CMake、Kotlin 和 Gradle。
3. `pwsh -NoProfile -File android/Build.ps1` 输出同包名、HNR 调试签名的 APK。 `pwsh -NoProfile -File android/Build-Gradle.ps1` 构建 Gradle 调试版。Gradle 版可使用独立调试证书，两者不保证可以直接覆盖安装。
4. 准备 HNR 目录内的 Android API 35 x86_64 镜像后运行 `android/Smoke-Emulator.ps1`。它仅选中自己的模拟器，使用独立 ADB 端口和虚拟设备数据。
5. 重现 ARM64 独立验证：使用 NDK r28c 的 `clang++ --target=aarch64-linux-android26 -std=c++17 -O2 -static -Iandroid/native android/native/runtime.cpp android/tests/NativeSmoke.cpp -o work/android-build/native-smoke`，然后以 `qemu-aarch64-static` 运行编译出的文件，并传入 `work/android-build/assets/native-exit.nro`。

保留 [M0–M4 任务书及对接设计](../docs/M0-M4.md) 和 [第三方许可](../docs/licenses/README.md)。本轮源码、SDK、工具缓存、签名和模拟器运行都在独立 HNR 工作目录。实际 APK、NRO 与源代码包的校验值见 `android-native-sha256.txt`。
