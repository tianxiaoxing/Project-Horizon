# HNR 0.10 · Horizon 立体声输出

内置的 `native-audout.nro` 是原创 ARM64 Homebrew。它从 `sm:` 获取 `audout:u`，通过 TLS 发送 SVC 0x21，协商 48 kHz 双声道有符号 16 位 PCM，提交 2,400 个立体声帧并取回对应的缓冲区标记。APK 的「运行标准音频样本」与 NRO 导入入口共用 Android AudioTrack。导入文件走受限 C++ 解释执行。可信内置样本在 AArch64 可用时会使用经检查的原生算术块。

## 已实现的 IPC

| 服务 | 范围 |
| --- | --- |
| `sm:` | 注册客体，取得 `audout:u` 会话句柄 |
| `audout:u` | 命令 1，用普通 MapAlias A/B 描述符打开默认设备 `DeviceOut` |
| `IAudioOut` | 命令 0、1、2、3、5，查询状态、启动、停止、提交、轮询释放标记 |

IPC 使用既有客体地址空间检查，限制缓冲区容量、PCM 格式和会话时长。释放标记表示宿主已复制并接收数据，声卡播放进度暂无客体接口。停止会话拒绝新的提交，APK 会在退出时有界等待并释放 AudioTrack。该切片每次运行使用一种音频格式，原 HNR 自有协议的 16 kHz 单声道样本继续可用。

现代 AutoSelect、可等待的缓冲区完成事件、全套 libnx 服务初始化、NVN 和真机音频仍待验证或实现。该实现参考公开 ABI，测试样本和实现由本仓库编写。 [libnx 音频输出实现](https://github.com/switchbrew/libnx/blob/master/nx/source/services/audout.c) · [libnx AudioOutBuffer 定义](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/services/audout.h)

## 重现

- 在仓库根目录运行 `android/Build.ps1` 生成签名 APK。查看 `android-audout-build.txt` 的包名、双 ABI 和签名信息。
- 连续运行 `android/tests/Build-Instrumentation.ps1` 与 `android/Smoke-Emulator.ps1 -RuntimeOnly`。Android 测试校验 48 kHz 双声道 PCM 的内容和 AudioTrack 写入，分别通过 APK 内置和导入路径运行，日志在 `android-audout-emulator.txt`。
- ARM64 验证将 `runtime.cpp hipc.cpp relocate.cpp graphics.cpp media.cpp` 与 `android/tests/NativeSmoke.cpp` 交叉链接，按 `native-exit`、`native-ipc`、`native-tls`、`native-loader`、`native-graphics`、`native-media`、`native-audout` 顺序传入构建出的七个 NRO。QEMU 日志在 `android-audout-arm64.txt`。测试检查每个立体声采样、状态切换、错误提交、单次释放以及音频端口不可用时的失败结果。


## 验证结果

- 签名 APK 和独立 Gradle Debug 构建均通过。Gradle 日志见 `android-audout-gradle.txt`，APK 界面验证见 `android-audout-ui.txt`。

- ARM64 QEMU 在原生算术和解释模式中均运行到退出码 42。两个模式都收到一段正确的双声道 PCM，并验证非法和重复提交未进入播放端口。
- Android x86_64 模拟器安装了签名 APK。内置和导入样本均写入 AudioTrack。界面上的「运行标准音频样本」返回 `cpp-interpreter:42` 并报告写入 4,800 个交错采样。旧版 IPC、Vulkan 和停止路径也通过了验证。
- 本轮验证在 QEMU 和 Android 模拟器完成。OPPO Pad 3 Pro 上的音频输出留到集中验收。
