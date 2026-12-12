# HNR 0.20 · 安卓桌面与游戏运行

覆盖安装同签名的 0.19 即可。打开后选择桌面卡片，触屏点选后再点一次，或用方向键选择后按 A。自制游戏直接进游戏。Homebrew Menu 保留原版程序库，EdiZon 等 NRO 仍从那里启动。

## 直接玩

| 桌面卡片 | APK 内的包 | 操作 |
| --- | --- | --- |
| 2048 | 2048.nsp | 滑动棋盘、按屏幕方向键或手柄方向键。B 开新局。点“保存并退出”、按手柄 Start 或安卓返回键，游戏保存棋盘和分数并返回桌面。 |
| Orbit Pong | Orbit Pong.xci | A 发球，按住上、下移动左侧球拍。B 重置比分。先得 5 分获胜。按 Start、点“退出”或按安卓返回键回桌面。比分不跨局保存。 |

也可点“导入”，用安卓系统选择器打开兼容的 NSP、XCI 文件。每次选文件都会重新读包。首次正常退出后，HNR 在应用私有目录保存校验过的主程序，后续从卡片启动不再依赖原路径。相同主程序的两个封装共用一张卡片与一份存档，卡片显示最后导入的格式。游戏标识取 main 文件的 SHA-256，换编译版本不保证延续存档。游戏库上限 12 个，含内置两款。

## 验证范围

本地样本来自 [Bernardo Giordano 的 2048 1.1.0](https://github.com/BernardoGiordano/2048/releases/tag/1.1.0) 和 [Orbit Pong](https://github.com/jzc9307/NEXARC-Emulator/tree/51ea42526b562c8e0f2b955d389b062d4c37d272/Homebrew/OrbitPong)。上游发布物是 NRO。构建脚本提取原始代码、只读数据、可写数据与 BSS 大小，重封为独立 NSO0 并组装明文 Program NCA3 和 Meta NCA3。测试用 NSP、XCI 无签名和主机证书，不供主机安装。游戏逻辑、画面和存档内容均由客体 ARM64 程序产生。Orbit Pong 无内置封面，桌面图标为 HNR 绘制。

运行时从 PFS0 或 HFS0 的 secure 分区读取 Program NCA3。验证文件范围、分区及 ExeFS 分块 SHA-256，检查 main.npdm，从 main 解析 NSO0，按需 LZ4 解压、校验并映射可执行段、只读段、数据段和零初始化 BSS。以进程参数进入客体地址空间。Unicorn 运行 ARM64，HNR 提供前台应用、手柄、虚拟文件系统和线性帧缓冲。游戏不走 hbmenu 的 NRO 路径。帧缓冲接口通过两种已验证的 libnx 编译特征定位。2048 按输入更新，Orbit Pong 连续绘制。

**普通加密 XCI、NSP 游戏无法运行。** 当前限单一 main、明文代码分区、两层 SHA-256、初始化映像含 BSS 不超过 16 MiB、ExeFS 不超过 34 MiB。没有完整 RomFS、多 NSO 动态链接、Tegra GPU 图形翻译、补丁或 DLC 支持。其他 libnx 构建也可能因库实现不同被拒绝。测试未提供商用游戏实样，也没有验证主机、OPPO Pad 3 Pro、Android 16 或实体手柄。模拟器帧率不代表平板性能。

## 本地重建和验证

在仓库根目录按 samples/hbmenu/README.md 准备 Android 工具链、Unicorn 和签名。HNR_PACK 指向最初提供的整合包，沿用其中的引导器和 EdiZon。按 android/tests/package_games.py 开头列出的来源准备两个游戏的 NRO 和许可。源码包已含这两份上游游戏文件及来源。执行以下命令。

```powershell
python android/tests/package_games.py
pwsh -File android/Build.ps1 -Compatibility
pwsh -File android/tests/Build-Instrumentation.ps1 -CompatibilityApk
```

- 用 JDK 17 编译 android/src/org/hnr/experimental 中 HorizonPackage.java、NsoImage.java 及 android/tests/PackageCheck.java。按顺序传入原始 atmosphere/hbl.nsp、整合包根目录 hbmenu.nsp、对应的 NSO、NSP、XCI 与上游 NRO，分别测两款游戏。
- NativeIntegration 在专用 Android 模拟器上比较 2048 棋盘像素、跨包恢复和 Orbit Pong 画面中球拍与球的实际位移。
- android/tests/HbMenu-RoundTrip.ps1 -Adb <adb.exe> -Game -Evidence <目录> 从安卓文件选择器运行两种封装并重启。该脚本仅在专用测试模拟器运行，会写入测试下载目录并更新测试存档。
- 本地个人验证版本。许可及来源见 android/COMPAT-NOTICE.txt 和 APK 内许可文件。原整合包的中文 EdiZon 没有附对应修改源码。2048 的上游位图字体没有完整的独立再分发授权记录。请勿公开分发此 APK 或测试游戏包。
