# HNR · Android 更新记录

[最新测试版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/hnr-v0.40-test) · [历史安装包](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/hnr-archive-0.1-0.39) · [SHA-256](docs/SHA256SUMS.txt) · [版本来源](docs/ARCHIVE.md)

版本按 Android versionCode 从新到旧排列。点版本号浏览该版本的源码。0.14 与 0.15 是同一源码节点的两套构建。0.38 与 0.39 标为还原版源码。详细说明中的实测以当时的本地构建为准。

## 近期版本 · 校验、修复和流畅度

| 版本 | 编号 | 主题 | 本次更新 |
| --- | ---: | --- | --- |
| [0.40-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.40-test) | 42 | [着色器缓存与帧稳定性](docs/HNR-0.40-test.md) | 缩短实时 SPIR-V 优化流程，重启时完整优化并缓存。复用图形命令缓冲，记录慢帧与编译耗时。720p 关闭插帧的跳跃攻击片段实测 29.43 FPS，首次遇到新效果仍可能卡顿。 |
| [0.39-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.39-test)（还原） | 41 | [完整性修复与后台暂停](docs/HNR-0.39-test.md) | 增加只读校验、匹配副本、另存修复和回读确认。支持暂停、切后台和恢复，系统回收进程后仍需读档。 |
| [0.38-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.38-test)（还原） | 40 | [手机读档异常诊断](docs/HNR-0.38-test.md) | 记录完整性错误 0x0023F802 和读请求，改善重名副本识别、宽屏手柄布局及加载页退出。在手机上对照不同副本定位读档异常。 |

## 手机图形与运行库

| 版本 | 编号 | 主题 | 本次更新 |
| --- | ---: | --- | --- |
| [0.37-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.37-test) | 39 | [统一启动与缓存预热](docs/HNR-0.37-test.md) | 合并启动入口，按游戏预热已有程序，增加动作前后采样。720p 移动片段关闭插帧时约 28.96 FPS，开启后约 59.44 显示帧，含补间帧。 |
| [0.36-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.36-test) | 38 | [Adreno 750 适配](docs/HNR-0.36-test.md) | 优先使用本地文件描述符读取完整 XCI，调整 Adreno 着色器优化。在 OPPO Pad 3 Pro 验证开场地下区域。 |
| [0.35-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.35-test) | 37 | [安卓本机 Vulkan](docs/HNR-0.35-test.md) | 引入基于 Kenji-NX 的手机运行路径，接入 GPU 命令队列、纹理转换、着色器、交换链和 AAudio。 |
| [0.34-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.34-test) | 36 | [纹理与着色器](docs/HNR-0.34-test.md) | 加入分块纹理解排、SPIR-V 资源关联和实验性 Vulkan 显示。该版安卓完整游戏仍由 suyu 执行。 |
| [0.33.1-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.33.1-test) | 35 | [小堆兼容与报告复制](docs/HNR-0.33.1-test.md) | 改为分块处理验证数据，降低应用堆需求。错误弹窗可复制当前运行报告。 |
| [0.33-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.33-test) | 34 | [NVN 提交验证](docs/HNR-0.33-test.md) | 验证部分原程序图形函数、区域清除和队列提交，核对颜色、深度与模板。独立测试不计作游戏首帧。 |

## 桌面与游戏库

| 版本 | 编号 | 主题 | 本次更新 |
| --- | ---: | --- | --- |
| [0.32-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.32-test) | 33 | [自制程序图形服务](docs/HNR-0.32-test.md) | 通过 HNR 的 nvdrv、NvMap 和 VI 处理受测 libnx 帧缓冲区，用 Vulkan 核对画面转换。 |
| [0.31-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.31-test) | 32 | [玩家与虚拟手柄](docs/HNR-0.31-test.md) | 精简游戏桌面，新增玩家资料、独立存档和虚拟手柄练习，诊断功能收进设置。 |
| [0.30-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.30-test) | 31 | [大文件断点续传](docs/HNR-0.30-test.md) | 用前台服务维护下载任务，支持中断后续传。曾以 16 GiB 合成数据验证，实际账号和网络条件会影响结果。 |
| [0.29-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.29-test) | 30 | [网盘游戏库](docs/HNR-0.29-test.md) | 加入百度与夸克网盘浏览和下载入口。账号授权与下载限制仍由服务商控制。 |
| [0.28-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.28-test) | 29 | [目录浏览与内嵌封面](docs/HNR-0.28-test.md) | 从 Android 文档提供方扫描游戏，读取内嵌图标，减少重复导入。 |
| [0.27-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.27-test) | 28 | [持久游戏目录](docs/HNR-0.27-test.md) | 记住已授权的游戏目录，加入桌面媒体与窗口诊断。公开包使用 HNR 合成提示音。 |
| [0.26-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.26-test) | 27 | [压缩格式识别](docs/HNR-0.26-test.md) | 解析 PFS0 目录区分普通与压缩内容，增加 NSZ 解压和校验，减少按扩展名误判。 |

## 完整镜像与手机调试

| 版本 | 编号 | 主题 | 本次更新 |
| --- | ---: | --- | --- |
| [0.25-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.25-test) | 26 | [大文件与桌面反馈](docs/HNR-0.25-test.md) | 优先检查文件头再选择加载器，修正大文件分派，加入桌面反馈、手柄震动与 qlaunch 试验入口。 |
| [0.24-test](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.24-test) | 25 | [手机运行报告](docs/HNR-0.24-test.md) | 加入显示窗口重连、核心时序协商与本地报告，分开记录载入、首帧和退出。 |
| [0.23-dev](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.23-dev) | 24 | [本机配置与更新包](docs/HNR-0.23-dev.md) | 加入本地配置格式检查、固件 ZIP 导入、单次更新包关联与 BGRA8 离屏检测。 |
| [0.22-dev](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.22-dev) | 23 | [文档直读与退出](docs/HNR-0.22-dev.md) | 调整 Android 文档访问、Vulkan 初始化、ARM64 图像呈现和停止顺序，改善大文件载入与清理。 |
| [0.21-dev](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.21-dev) | 22 | [完整镜像加载器](docs/HNR-0.21-dev.md) | 加入 ARM64 完整镜像加载器和 Vulkan 显示路径。此时仍缺少商业游戏的安卓真机首帧证据。 |

## 自制程序兼容

| 版本 | 编号 | 主题 | 本次更新 |
| --- | ---: | --- | --- |
| [0.20](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.20) | 21 | [NSP 与 XCI 自制程序](docs/HNR-0.20.md) | 支持从桌面启动明文容器内的自制程序，验证输入、画面和退出。此阶段仅验证自制程序。 |
| [0.19](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.19) | 20 | [桌面与第三方 NRO](docs/HNR-0.19.md) | 增加桌面和 nx-hbloader 路径，验证从原版菜单打开第三方程序及退出。公开包移除私用汉化程序。 |
| [0.18](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.18) | 19 | 原版 hbmenu | 启动未修改的 nx-hbmenu 3.6.1，处理 Npad 输入、菜单帧和 NextLoadPath，退出后重开菜单。 |
| [0.17](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.17) | 18 | 菜单移植验证 | 通过移植的 ARM64 菜单选择程序、运行自制游戏和返回程序库。 |
| [0.16](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.16) | 17 | 显示服务与系统存档 | 接通 libnx 显示会话，按程序隔离存档，用 Display Journal 验证写入和重开。 |
| [0.15](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.15) | 16 | libnx 启动 | 兼容构建引入 Unicorn 和扩展系统服务，验证上游 libnx 启动过程。 |
| [0.14](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.14) | 15 | 基础兼容构建 | 增加目录操作、SurfaceView 显示和手柄输入，保留轻量执行路径。与 0.15 共用当时的构建源码。 |

## 音视频与程序加载

| 版本 | 编号 | 主题 | 本次更新 |
| --- | ---: | --- | --- |
| [0.13](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.13) | 14 | 程序独立存储 | 接通文件系统服务，支持程序保存文件，重启后继续读取。 |
| [0.12](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.12) | 13 | C 自制程序入口 | 检查启动参数和装载环境，运行用 C 编写的自制程序。 |
| [0.11](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.11) | 12 | 音频事件 | 支持等待音频缓冲区播放完成，程序可以按事件补充后续数据。 |
| [0.10](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.10) | 11 | 立体声播放 | 实现 audout 的音频服务请求，将程序提交的采样送往 Android 立体声输出。 |
| [0.9](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.9) | 10 | 音画连续输出 | 在可取消的会话里传送连续视频帧和 PCM 音频，为长时间运行提供基础。 |
| [0.8](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.8) | 9 | Vulkan 画面输出 | 将测试程序的画面命令交给 Vulkan 渲染，再通过 Android Bitmap 显示。 |
| [0.7](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.7) | 8 | 程序库与 NRO 加载 | 处理重定位和堆空间，支持将 NRO 导入程序库后启动。 |

## 早期执行环境

| 版本 | 编号 | 主题 | 本次更新 |
| --- | ---: | --- | --- |
| [0.6](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.6) | 7 | 线程与控制流 | 增加线程本地缓冲区、受限栈和分支处理，扩展自制程序可用的服务调用路径。 |
| [0.5](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.5) | 6 | 服务调用 | ARM64 程序可向 Horizon 服务发送基础 CMIF 请求，并读取应答。 |
| [0.4.1](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.4.1) | 5 | 显示程序调试信息 | 在退出结果旁显示来自程序的调试文本，便于对照运行过程。 |
| [0.4](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.4) | 4 | 调试输出后继续执行 | 处理调试输出系统调用，程序打印信息后可以继续运行到退出。 |
| [0.3](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.3) | 3 | 首个 ARM64 NRO | 接通 Kotlin、JNI 和原生执行层，让第一个 ARM64 测试 NRO 在应用中执行并返回。 |
| [0.2](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.2) | 2 | 内存、存档与像素输出 | 为测试程序加入受限内存、持久保存和像素显示，能在重复运行时核对文件和画面。 |
| [0.1](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr-v0.1) | 1 | 独立安卓原型 | 内置受限指令解释器，能加载小型测试程序，查看退出结果。建立应用私有目录，隔离导入内容。 |
