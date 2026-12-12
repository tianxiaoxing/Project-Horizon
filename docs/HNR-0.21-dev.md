# HNR 0.21-dev · 安卓原文件加载

**开发记录，未发布。** 本地没有可用于验收的原版商业游戏 XCI 或 NSP，也没有对应的授权运行资料。商业游戏的可操作画面、游戏内退出和返回桌面仍未验证。0.20 的自制游戏留作回归，不计入商业游戏兼容性。

## 安卓桌面

在 HNR 桌面点“导入”选择本地 XCI 或 NSP。游戏卡片使用文件名，重新打开 HNR 时恢复只读授权。点选后按 A 启动，长按卡片可移除引用和缓存，保留原文件与存档。

- 原文件直接交给独立的 `:retail` 进程。完整包保留 NCA、模块和资源分区，不提取单个 main 来执行。0.20 的明文单模块仍走旧路径。
- 优先使用文档描述符。若系统只允许通过已授权的描述符读取，HNR 在私有缓存中保留最近一份原样副本，显示进度，退出可取消。需有足够的剩余空间。文件移动或存储权限过期后需重新选择。
- 兼容版把 ARM64 核心放在同一个 APK。上游的手柄模块在初始化时就要访问本机 UDP 端口，因此此构建声明 Android 的 INTERNET 权限。该权限本身可访问网络。核心的联机选项关闭。
- 系统资料只接受用户明确选取、获得授权的本机配置。文件存于私有目录，禁用 Android 备份。APK 不附带专有密钥、系统固件或商业游戏。需要额外系统内容的游戏仍可能无法启动。
- 启动前检查 Vulkan 1.1 与所用核心要求的四项扩展。通过该检查仅表示具备基础图形条件。前端将 XRGB8888 帧转换到 Android Surface。重复、全黑、纯色和仅透明度变化的帧都不触发首帧提示。支持虚拟按键、双摇杆和安卓手柄。顶部“退出”或系统返回会停止本次进程，回到选中的桌面卡片。

## 已实测的范围

- 安卓 ARM64 API 26 上，从系统文件选择器导入整合包中未修改的 `hbmenu.nsp`（363,736 字节，菜单工具），恢复卡片再启动。实际进入 suyu 的 `retro_init` 和 `retro_load_game`。核心因缺少本机资料拒绝加载。该模拟器没有 Vulkan 设备。进程退出后桌面显示错误，仍选中原条目。
- 安卓 ARM64 API 30 的虚拟机在调试服务可用前崩溃，关闭模拟 Wi-Fi 后重试仍未完成启动。未获得该环境的 Vulkan 或应用运行结果。本轮没有使用 ARM64 真机。
- 安卓 x86_64 API 35 上，复现并修复系统拒绝按路径重开文档的问题，验证移除条目后下载目录中的文件仍在。该架构没有内置 suyu 核心。18 项旧版安卓回归通过。
- ARM64 和 x86_64 都验证了输入采样、1280×720 真实 Surface 回读、色彩、行距、留边、空白帧及中断。x86_64 另用 HNR 的 Vulkan 测试图验证按右键后区域移动及回读颜色。该驱动能运行基础 Vulkan 测试，但缺少核心要求的 `VK_KHR_driver_properties` 等扩展。复跑命令见 [RetailSurfaceSmoke.cpp](../android/tests/RetailSurfaceSmoke.cpp)。
- 最终开发版在 x86_64 上重跑了 18 项回归和图形测试。ARM64 API 26 的整包测试早于最后一次驱动扩展检查和提示文案调整。
- [PackageCheck.java](../android/tests/PackageCheck.java) 覆盖原始菜单包、多模块、大文件路由和损坏数据。8 GiB 是模拟的声明长度，只验证读取前缀即可分流。

## 本机构建

沿用 [0.20 的工具链和本地输入](HNR-0.20.md)。另从 [suyu 发布页](https://github.com/suyu-emu/suyu-main/releases/tag/v0.1.4) 取 `suyu-libretro-android-arm64.zip`，保存为 `work/021/libretro.zip`。从相同发布页的 `suyu-v14.1.0-source.tar.gz` 取 `src/libretro_core/libretro.h` 放到 `work/021/libretro.h`。

[Build-Retail.ps1](../android/Build-Retail.ps1) 固定校验压缩包、头文件和未修改的库。二进制自报 suyu v14.1.0，提交 347fcf91d9。构建时仅重命名为 `libhnr_suyu.so`。许可证与来源见 [COMPAT-NOTICE.txt](../android/COMPAT-NOTICE.txt)，私有测试构建不作分发。

执行 `./android/Build.ps1 -Compatibility` 后，应用包名仍是 `org.hnr.experimental`，开发版版本号为 22，不覆盖原 0.20 发布包。
