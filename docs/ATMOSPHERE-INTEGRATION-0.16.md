# HNR 0.16 系统兼容与来源记录

兼容 APK 的包名为 `org.hnr.experimental`，versionCode 为 17。迁移包实际的 main 是 0.15（04cd307），其父提交为任务书中的 0.13（35bcccb）。0.15 已有目录枚举、HNF1/HNF2、Unicorn 和 SurfaceView。本轮增加显示服务、系统存档以及使用真实 libnx 客户端的开源演示。

## 整合包实测

只读打开 ZIP，以 GBK 解码未标 UTF-8 的成员名，对全部成员做 CRC 校验。压缩包 527,373,215 字节，6,284 条记录，其中 4,594 个文件、1,690 个目录项，展开共 612,957,040 字节。检查通过，无重复成员名。结论覆盖收到的这份归档。SHA-256 为 `a68364f3dcf2201f441ffec1988bc8add83b2ab5681e532c5889288ca6280517`。

| 目录或文件组 | 文件数 | 展开字节 | 对应组件和配置 |
| --- | ---: | ---: | --- |
| atmosphere | 35 | 10,644,636 | 核心 package3、stratosphere.romfs、配置和模板、5 组模块、6 个 exefs 补丁文件 |
| bootloader | 20 | 3,590,305 | hekate_ipl.ini 的三个启动条目引用同一 package3，各自选择 emuMMC 或 sysMMC 及图标；nyx.ini 对应 Nyx |
| SaltySD | 1,243 | 1,199,950 | 5 个 ELF、exceptions.txt、1 个 flags 文件。FPSLocker 有 1,235 个 YAML 和 1 个 .bak；exceptions.txt 不能用作崩溃实测证据 |
| Switch23.5.0 | 238 | 340,438,016 | 全为 NCA。版本依据目录名及 package3 声明，未解密或验证系统内容签名 |
| switch | 79 | 134,999,549 | 11 个 NRO，以及 OVL、语言资源、应用配置 |
| emuiibo | 2,966 | 119,141,051 | 模拟外设的数据资源 |
| config | 7 | 2,477 | Tesla、sys-clk、status-monitor、ovl-sysmodules、sys-patch 配置等 |
| 根目录散件 | 6 | 2,941,056 | boot.dat、boot.ini、exosphere.ini、hbmenu.nro、hbmenu.nsp、payload.bin |

package3 的 PK31/FSS0 元数据给出 Atmosphère **1.12.2**、最高 HOS **23.5.0** 和 Git 短号 **4e3f3703**，与官方标签相符。bootloader/update.bin 内有 v6.5.5 字符串。根目录 payload.bin 的大小和摘要均不同，未将其归为同一构建。[包头生成代码](https://github.com/Atmosphere-NX/Atmosphere/blob/1.12.2/fusee/build_package3.py) · [Hekate 包头读取代码](https://github.com/CTCaer/hekate/blob/v6.5.5/bootloader/hos/pkg3.c)

五份 toolbox.json 标明 SaltyNX 1.7.5、sys-clk、emuiibo、sys-patch 和 Tesla。每组均含 exefs.nsp 和 flags/boot2.flag。FPSLocker 的界面在 switch/.overlays，逐游戏配置在 SaltySD/plugins/FPSLocker。[SaltyNX](https://github.com/masagrator/SaltyNX) · [FPSLocker 配置库](https://github.com/masagrator/FPSLocker-Warehouse)

下表版本直接读取自 NRO 的 ASET/NACP。除 hbmenu 外，未建立与上游发行文件逐字节相同的证据。包内无统一许可证清单，工具名称及本地化元数据不足以确认二进制的再分发许可。

| Homebrew | NACP 版本 | 用途与测试选择 |
| --- | --- | --- |
| nx-hbmenu / switchbrew | 3.6.1 | 兼容性样本；与保留的官方发行 NRO 的 SHA-256 相同，为 `6cf6d130515723ebe0041c2479420caf9726895087439ff7b2e528c2ed39c100` |
| Awoo Installer、DBI | 1.3.6、898 | 安装与设备管理工具 |
| EdiZon、JKSV | 3.8.37、12.02.2025 | 存档管理，涉及其他标题和存档的访问权限 |
| NXThemesInstaller、Daybreak | 空、1.0.0 | 主机主题安装和系统更新 |
| Linkalho、Tencent switcher GUI | 2.0.2、0.1.1 | 主机账户或设备专用功能 |
| sys-clk | v1.0.2-5b1baad | 配套频率管理模块 |
| sphaira、wiliwili | 均为空 | 程序管理与媒体应用，依赖更广的图形、资源与网络服务，未作为通过样本 |

## 上游组件、代码复用和许可证

| 上游与版本 | 源码职责 | HNR 处理 |
| --- | --- | --- |
| Atmosphère 1.12.2，`4e3f37038d9e82dde7054897213ab32b2ecf651f`，GPL-2.0 | Fusée 负责引导加载；Exosphère 属于安全监控器；Thermosphère 是上游描述的 EL2 方向；Mesosphère 实现内核。未将 Thermosphère 认定为该包已交付的独立模块 | Android 管理内核和进程隔离，HNR 在应用进程内实现客体内存、句柄与 SVC |
| 同一 Atmosphère 源码树 | Stratosphère 提供系统模块和用户态服务组织方式，libstratosphere 区分文件、目录及不同打开模式。Troposphère 指应用级兼容补丁 | 参考接口与生命周期；HNR 自行实现服务分发和快照持久化 |
| Hekate v6.5.5，`9593272c54f8dc127a5a25f91e1ac90e1be6205d`，GPL-2.0 | 从全局配置和命名条目选择启动目标并解析包头 | 借鉴按条目选择配置的方式；HNR 启动入口仍为 Activity 和应用内运行时 |
| libnx v4.12.0，`7644c9b26099aa2d2145bc72a21ee24190e92085`，ISC | CMIF 客户端、SVC 封装、VI 与 FS 请求布局 | 演示直接编译未修改的 IPC 头文件和 svc.s；HNR 自有演示代码与链接布局为 MIT。演示使用精简入口，未链接完整 libnx CRT |
| nx-hbmenu v3.6.1，`fd26270a4e4b6994886a57b0738d98229ab4094e`，项目 ISC，依赖各有许可 | 原版开源 Homebrew | 仅用于独立测试包；用户安装的 HNR APK 不携带该二进制 |
| Unicorn 2.1.4，`8028ec436f2d9376525352dd38ed9ed6b9f6be10` | 含 QEMU 派生代码的 ARM64 客体执行器 | 沿用迁移包的双 ABI 库，本轮未修改。兼容 APK 按工程既有 GPLv2 声明配套交付匹配源代码 |
| HNR、Kotlin、Android NDK | HNR 自有文件保留 MIT；Kotlin stdlib 2.2.21 编入 DEX；NDK r28c 提供静态 C++ 运行库 | APK assets 包含 libnx 许可、Unicorn COPYING、Kotlin LICENSE/NOTICE、NDK NOTICE。源码包带精确的 Unicorn 和 libnx 源码归档 |

[Atmosphère](https://github.com/Atmosphere-NX/Atmosphere/tree/1.12.2) · [文件系统接口](https://github.com/Atmosphere-NX/Atmosphere/blob/1.12.2/libraries/libstratosphere/include/stratosphere/fs/fs_filesystem.hpp) · [Hekate 配置选择](https://github.com/CTCaer/hekate/blob/v6.5.5/bootloader/main.c) · [libnx](https://github.com/switchbrew/libnx/tree/v4.12.0) · [hbmenu 许可](https://github.com/switchbrew/nx-hbmenu/blob/v3.6.1/LICENSE.md) · [Unicorn](https://github.com/unicorn-engine/unicorn/tree/2.1.4)

整合包中还能辨认出 FPSLocker 和 emuiibo，上游项目许可文件均为 GPLv2。未核实来源的第三方本地构建仅列入清点。HNR 发布包没有引入这些程序、芯片启动代码、任天堂内容或整合包配置。[FPSLocker 许可](https://github.com/masagrator/FPSLocker/blob/main/LICENSE) · [emuiibo 许可](https://github.com/XorTroll/emuiibo/blob/master/LICENSE)

下列是候选上游仓库中可逐项核对的许可文件。许可证描述源码项目，不能替本地化二进制证明构建来源。

| 组件 | 上游许可 |
| --- | --- |
| Awoo Installer、JKSV | GPLv3。[Awoo](https://github.com/Huntereb/Awoo-Installer/blob/HEAD/LICENSE) · [JKSV](https://github.com/J-D-K/JKSV/blob/HEAD/LICENSE) |
| EdiZon-SE、NXThemesInstaller | GPLv2。[EdiZon-SE](https://github.com/tomvita/EdiZon-SE/blob/HEAD/LICENSE) · [SwitchThemeInjector](https://github.com/exelix11/SwitchThemeInjector/blob/HEAD/LICENSE) |
| sphaira、wiliwili | GPLv3。[sphaira](https://github.com/ITotalJustice/sphaira/blob/HEAD/LICENSE) · [wiliwili](https://github.com/xfangfang/wiliwili/blob/HEAD/LICENSE) |
| Tencent switcher GUI | 仓库带 GPLv3，README 另有用途声明。未采用其代码。[仓库](https://github.com/CaiMiao/Tencent-switcher-GUI) |
| Tesla 的 nx-ovlloader | ISC。[许可文件](https://github.com/WerWolv/nx-ovlloader/blob/HEAD/LICENSE.md) |
| sys-clk、SaltyNX、DBI、Linkalho | 本轮未确认交付二进制的再分发条件。[sys-clk](https://github.com/retronx-team/sys-clk) · [SaltyNX](https://github.com/masagrator/SaltyNX) · [DBI](https://github.com/rashevskyv/dbi) |

## 已实现的运行路径

- **显示服务**。SM 通过 vi:u 返回应用显示服务。来宾可取得 relay，打开、查询、关闭 Default，创建及销毁一层 stray layer，设置 FitToLayer。NativeWindow Parcel 引用会话中的生产者对象。Binder relay 实现强弱引用计数、CPU 生产者连接与断开。192 × 108 是现有 HNR 帧后端的逻辑上限；平板分辨率另由 Android 管理。未实现的生产者命令明确报错，来宾 Parcel 在 HNR 内解析。[Switchbrew VI 协议](https://switchbrew.org/wiki/Display_services) · [libnx 默认窗口](https://github.com/switchbrew/libnx/blob/v4.12.0/nx/source/display/default_window.c)
- **系统存档**。fsp-srv 域命令 23 和 52 按 system_save_data_id 创建和打开公共 System 空间的卷。当前支持无 UID、默认 rank/index、owner 与 flags 为零的子集。每个 NRO 最多 8 个系统卷，每卷数据上限 256 KiB、文件上限 64 KiB、条目上限 32。申请容量用于空间查询和配额。宿主通过 AtomicFile 提交整个快照。系统卷按 NRO 摘要和数值存档 ID 隔离；命令 18 使用原私有卷并继续读取 HNF1/HNF2。没有授权来宾访问主机或其他程序的系统存档。[libnx FS](https://github.com/switchbrew/libnx/blob/v4.12.0/nx/source/services/fs.c)
- **对象回收**。服务句柄及 FS 域对象在关闭时释放，32 个对象的限制按存活数量计算，旧 ID 不会指向新对象。协议回归包含 64 轮反复打开关闭、旧引用、旧卷格式、命名卷损坏、空间上限和隔离。
- **演示**。打开 HNR → 添加内置样本 → 显示与存档手记 → 运行所选程序。该 NRO 用 libnx 的客户端发送 SM、VI、FS 请求，从显示服务得到尺寸，通过系统卷持久化访问次数，并以标准 svcOutputDebugString 输出。用户也可经 Android 文档选择器导入单独的 NRO。演示没有服务端专用分支。第二次成功启动显示 `Display 192x108 / visit 2`。
- **原版 hbmenu**。0.15 停在请求 vi:u。0.16 里两次运行均经过图层创建和 IHOSBinderDriver 的 CONNECT（transaction 10），随后对句柄 0 发出命令 103，以 Horizon 结果 58369（InvalidHandle）进入 svcBreak。这与 libnx 的 ActivateNpad 调用一致。在 HNR 现有 no-applet 启动配置下，libnx 默认初始化会跳过 hidInitialize。后续需匹配 applet 生命周期和 HID 共享内存；原版菜单画面、输入、正常退出尚未通过。[初始化逻辑](https://github.com/switchbrew/libnx/blob/v4.12.0/nx/source/runtime/init.c) · [HID](https://github.com/switchbrew/libnx/blob/v4.12.0/nx/source/services/hid.c)
- **图形及扩展**。程序库的“此程序使用软件绘图”按 NRO 摘要保存，同时作用于最终帧和流式帧。默认使用已有 Vulkan / 软件回退路径。SurfaceView 继续呈现 HNR 绘图命令产生的帧。后续 BufferQueue 需要可排队缓冲区、同步和像素布局转换；标准 NVN 还要翻译 GPU 资源、命令及着色器，应分别验证。Adreno 750 的性能与驱动行为留待真机。动态插件 ABI、运行时补丁执行、标准 NVN 尚未实现。

## 构建与复测

Windows x64，PowerShell 7 与 Git。在已恢复的 HNR 源码根目录执行。迁移包提供离线 Android SDK/NDK、Kotlin、Unicorn 双 ABI 库和原签名。

```powershell
./android/Build.ps1 -Compatibility
./android/tests/Build-Instrumentation.ps1 -CompatibilityApk
./android/Smoke-Emulator.ps1 -Full -CompatibilityApk
./tests/Run.ps1
```

独立源码包将 libnx 和 Unicorn 的精确源码归档置于 `work/homebrew-upstream`。若从零恢复，按 android/toolchain.lock.json 取得并校验 JDK、平台 36 与 Build Tools，按 android/Build.ps1 开头列出的路径将归档与展开目录放在 work/android-tools。运行 android/Setup-Native.ps1 安装固定的 NDK、CMake、Kotlin。以下两条命令重编译 Unicorn，并从官方发行取得测试用 hbmenu。重编译 Unicorn 建议使用短英文路径。

```powershell
./android/tests/Build-CompatibilityProbe.ps1 -Abi x86_64 -FetchUpstream
./android/tests/Build-CompatibilityProbe.ps1 -Abi arm64-v8a
```

覆盖升级使用迁移包原有的 `work/android-build/hnr-debug.p12`。从源码签署独立开发构建时可在此位置放入自有开发密钥并相应修改签名参数；只有原签名能覆盖原应用。源码交付包不包含私钥。演示源码位于 samples/display-journal，随兼容版自动编译为 `work/android-compat-build/assets/display-journal.nro`。Build.ps1 不带开关时仍生成历史 foundation 开发构建。

本次构建验证含 arm64-v8a、x86_64 两种 ELF、APK v2/v3 签名及 16 KiB 对齐。Android 执行记录来自 API 35 x86_64 模拟器，ARM64 NRO 在其中通过 Unicorn 执行。OPPO Pad 3 Pro / Android 16、原生 ARM64 Vulkan 驱动及手柄尚待集中验收。

## 版本验收记录

- 模拟器以 0.15 建立程序库，再通过同签名 APK 覆盖安装 0.16。界面重新列出原有程序。在程序库实际连续运行“显示与存档手记”，两次正常返回 0，计数从 1 变为 2。
- 宿主回归 21 项通过。Android API 35 全量测试覆盖 NRO 导入、音频播放、Vulkan 像素、SurfaceView、存档提交恢复及取消。对选中的图形 NRO 强制使用软件后端后，从界面重新运行、重启 HNR、切换到另一个 NRO，验证配置可以保存并按程序隔离。
- 用 NDK r28c 将 android/tests/FilesystemSmoke.cpp 连同 hipc.cpp、media.cpp、storage.cpp 静态编译为 ARM64 ELF。使用迁移包附带的 Ubuntu qemu-aarch64-static，在 Android x86_64 模拟器的 Linux 内核上执行通过。覆盖 HNF1/HNF2、系统卷命令 23/52、容量限制、损坏检测、存活对象回收和旧句柄失效。
- 签名证书 SHA-256 为  fdbe36d0075955f52464cb344ed5a4747e668d93cb34318f0107d3437b31cc89。最终 APK SHA-256 为 1db35082a8475425035a8565ca309e0332d9510cde7d85c4d741cbc120beaacf。原始测试输出与构建日志在发布目录的 verification 中。
