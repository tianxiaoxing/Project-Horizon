# HNR Android 研究版

## 0.2 客体存档与画面

新版 APK 内提供三个样本。两个存档样本从客体程序发起写入和读回，结果分别为 42 和 7。应用为每个导入程序绑定独立的持久存档。图形样本通过客体缓冲区提交一幅 160×90 的原创像素画，Android 使用 Bitmap 显示。每个会话拥有独立的数据段和清零的 BSS，代码与只读数据不能被写入。

两个宿主服务使用 HNR 自定义 ABI，具体字节布局和返回码见 `docs/Fixture-ABI-v1.md`。原有退出样本仍打包保留。程序目录和已有存档沿用 0.1 的格式。本次 APK 哈希及构建记录见 android-sha256.txt 和 android-build.txt。

已完成 APK 构建、签名验证和桌面 JVM 上的实际存档及像素传递检查。模拟器环境检查确认本机支持 WHPX，Android 运行和 OPPO 验收未执行。后续开发重点为真实 homebrew 的装载与启动布局、Horizon 服务，以及输入与音频功能。

## 0.1 构建记录

2026-11-23，Windows x64 上已构建独立 APK。包名 `org.hnr.experimental`，最低 API 26，目标 API 36。本地调试证书和所有构建工具保存在 HNR 工作目录，源代码包不包含证书私钥。没有对主项目、Android 设备或设备系统执行变更。

应用提供系统文件选择器、两个自写样本、按内容识别程序、运行与停止请求，以及按程序摘要持久化的文本存档。日志记录会话结果与错误代码。应用内置样本预期返回 42 和 7。样本采用 HNR 的窄格式和固定入口，运行核心解释 MOVZ、直接分支和 SVC #7，其它指令和系统调用产生明确错误。程序库最多 8 项和 32 MiB 镜像，单镜像上限 16 MiB。解析器和执行核心共享应用内同一份 Java 源码，宿主 C# 是单独的参考实现。

构建命令为 `pwsh -NoProfile -File android/Build.ps1`。它使用锁定版本 Temurin 17.0.20.1+1、Android 平台 36 r02、Build Tools 36.0.0，先编译并运行 JVM 核心测试，再用 javac、D8、AAPT2、zipalign、apksigner 组装和验证 APK。无需 Gradle 或 Maven。工具按 `android/toolchain.lock.json` 下载和核对后，分别解压到 `work/android-tools/jdk`、`work/android-tools/platforms`、`work/android-tools/build-tools`。构建保留自己的调试签名，签名时间及 ZIP 元数据可能导致重建哈希变化。

已实测 C# 宿主回归 21/21 通过（含前轮固定语料）。Java 桌面 JVM 验证了两个样本的退出码、摘要一致性、12 项错误或停止场景以及重新执行。APK 通过 zipalign、v2/v3 签名、清单与样本打包检查。完整日志见 android-build.txt，与哈希记录一并保留。

尚无 Android 运行证据。界面、文件选择器、停止交互、重开后的存档与程序恢复、ABI 和实测页大小均留至 Android 验证。原生执行、RW→RX 设备探针、完整 NRO/MOD0、Horizon IPC、客体 VFS、输入、音频和图形还未完成。当前持久存档由 Android 界面调用，客体代码无法通过系统调用访问它。

后续优先补 Android 自动化验证环境和客体地址空间模型，再接入 IPC 服务及客体存档。功能达到目标后集中安排授权后的设备验收，覆盖两个程序交替运行、同名存档隔离、退出与失败后恢复、页大小及能力报告。该 APK 作为研发证据保留。
