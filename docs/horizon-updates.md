# Project Horizon 更新与回退

「更多 → 更新」从 [Project Horizon Releases](https://github.com/tianxiaoxing/Project-Horizon/releases) 查询版本。在更新页可选择稳定版或预览版，并通过 Android 安装器确认覆盖安装。

## 3.2.0.38 预览版

可覆盖安装 .37，原有直读目录、恢复码和备份继续有效。已有直读卡片点「精简占用」即可按需加载大型运行文件，无需重新迁移。新迁移会分组并行写入资源，校验完成后才切换。删除游戏可选择保留存档和配置，详见[游戏库说明](horizon-game-library.md#删除已编译游戏)。

按需加载需要新版启动器。回退前请先导出完整 .hznx 和存档备份，或保留完整直读目录及恢复码，在支持目录直读的版本重新接入。Android 不支持直接覆盖降级。

## 3.2.0.37 预览版

可覆盖安装 .36，之前导出的 .hznx 和对应恢复码继续有效。已有同一份游戏时，默认跳过重复导入。要重新导入，请在选择文件后勾选「恢复为独立副本」，预留一份游戏的可用空间。游戏存档仍需单独备份。已启用直读的用户可临时改为恢复到应用内，无需更改全局设置。详见[转换结果备份与恢复](horizon-game-library.md#转换结果备份与恢复)。

## 3.2.0.36 预览版

新增 [nx2Arm 固定目录直读](horizon-game-library.md#固定目录直读)。升级保留已有游戏和备份策略，用户按需授权和迁移。启用后只保留一份大型游戏资源，手动导出的备份除外。若需要降级，请先在直读目录可访问时导出完整 .hznx 及存档，旧版不能识别 .hzdir。

## 3.2.0.35 功能（随 3.2.0.36 一并发布）

- [Peanuts Native 0.2.2.1](https://github.com/igawa6/peanuts-native/releases/tag/v0.2.2.1-1) 的 Android 版本号为 200201。更新页同时识别三段和四段版本号，继续核对官方资源、包名和签名。安装仍由 Android 确认。
- nx2Arm 保留 v0.5.0-alpha01 和对应的 rolling r1 配置。新增[转换结果的导出与恢复](horizon-game-library.md#转换结果备份与恢复)。本次预览包内含 HNR 0.40 实验入口，直读原文件时需保留 XCI 或 NSP。
- DroidDeck 宿主基线仍为 0.7.11。更新页区分已选用的 0.8.0085 功能、PC 运行环境版本与最近 30 条公开发布中的商店组件。组件按发布时间选取，比较官方资源摘要与当前构建锁定的摘要，差异项需适配后再替换。

## 运行环境与修复

3.2.0.34 起，在启动器按 Start / F10 或进入更新页，选择「运行环境与修复」。

- **PC · Steam**　先查看 Linux 版本、下载源和可用空间。目录读取失败可重试，未安装可按需安装，有新版可更新。版本相同时进入「管理与修复」，在下一步明确选择「修复运行时」以保留 Steam、游戏和设置。桌面组件会在下次使用时重新安装。已有环境可先运行文件检查，再决定是否修复或切换 DXVK 版本。运行中的会话请先保存并退出。
- **Switch**　分别启用或停用内置 nx2Arm 与独立的 Peanuts Native（花生）。两者可同时启用，也可全部关闭。停用入口会保留已转换游戏和存档，内置工具链仍随 APK 提供。花生目录失去读取权限时重新选择原目录，授权后重新扫描。安装包校验失败时请核对官方版本。
- **下载中断**　Horizon、花生、Linux 运行包和 PC 组件有确定的大小和 SHA-256 时可复用校验通过的完整缓存。服务器支持续传且返回强 ETag、下载有新进度时，断线会自动尝试续传一次。仍失败可以手动重试，也可在 PC 页签切换自动选择或直连。源文件发生变化时可能需要重新下载。Android 应用安装仍由系统确认。

## 发布应用更新

使用 Project Horizon 现有包名和签名。给每次发布分配递增的 Android `versionCode`。例如 `versionCode 24` 对应 `3.2.0.24`，安装包文件名为 `Project-Horizon-3.2.0.24-arm64.apk`。

- 标签 `v3.2.0.24` 加普通发布对应稳定版。
- 同一命名规则配合 GitHub 的预发布标记，或带 `-preview` 的标签，对应预览版。
- 带 `-recovery` 的标签对应恢复包。需要退回旧行为时，使用已验证的旧代码构建恢复包，检查它能读取新版本留下的数据，再用高于待恢复版本的 `versionCode` 发布。恢复包使用同样的 APK 命名规则。

下载时检查 GitHub 提供的 SHA-256、大小和版本号。Android 确认覆盖安装后沿用原有应用数据。本地导入也接受同包名、同签名且 `versionCode` 不低于已安装版本的恢复 APK。

## 上游组件中心

**更多 → 更新** 可分别检查 Horizon 本体和官方上游组件。选择手动检查、自动检查并提示，或在空闲时更新兼容的 PC 运行环境。自动策略在启动器前台检查。外部运行环境 APK 保留 Android 安装确认。更新策略沿用已安装 PC 运行环境的空闲检查，首次下载 PC 环境仍使用初始设置流程。

- **Peanuts Native** 从 [官方 Releases](https://github.com/igawa6/peanuts-native/releases) 获取发布元数据。下载时校验来源、大小和 SHA-256，并核对 APK 包名 `dev.nxnative.android.peanuts`、发布签名、安装版本和导出的 `dev.peanuts.launch.LaunchActivity`。Peanuts Native 的游戏准备与存档在它自己的应用内管理。
- **nx2Arm** 使用 [v0.5.0-alpha01](https://github.com/zFitness/nx2arm/releases/tag/v0.5.0-alpha01) APK 中的基础编译环境、nx_extract 与 dmsh_xlate。对应的独立 rolling 配置 ZIP 已单独校验，可从环境设置选择启用或退回。上游 APK 内的 profiles.json 描述基础配置，与发布的 rolling ZIP 摘要不同。从 3.2.0.28 起，随 APK 提供官方 Edge 构建选项。打包脚本校验 83 个基础文件、5 个新增路径以及全部 88 份补丁的摘要。Edge 由上游 porter 按任务生成独立的编译目录，基础工具链和 rolling 配置保持独立。转换失败时重新选择基础版即可。
- **DroidDeck 0.8.0085 选取的功能** 包括 Recompa 和 Decomp Buddy 原生移植目录、Steam 攻略与本地时长读取、ProtonDB、Winlator 布局和设置搜索历史。安装社区移植 APK 需要 GitHub 发布链接、包名、大小、摘要、签名和 Android 确认。没有完整信息的项目可查看发布页。游戏数据由用户提供。
- **Steam 着色器预编译** 使用同一版官方 ARM64 Fossilize 回放工具及许可证。在升级后首次启动 Steam 时部署。默认手动，可在 PC 运行环境页开启空闲自动准备。依赖 Steam 的管线记录、Mesa 单文件缓存和兼容的 Vulkan 驱动。没有记录时不生成缓存。

### 3.2.0.29 的会话功能

本预览版沿用 [DroidDeck 0.8.0085](https://github.com/Droid-Deck/DroidDeck/releases/tag/0.8.0085) 的合成器、快照工具和功耗算法。通过原有 Horizon 菜单操作，内嵌部分无需另装 DroidDeck。

- **Steam 整机会话快照** 在 PC 运行环境页打开快照，再重新启动 Steam。打开侧栏的「会话」，选择「保存并退出」。确认后，Horizon 把 Steam、游戏进程、Vulkan 状态与手柄设备写到本机，完成后结束会话。在 PC 页按时间和大小选择恢复或删除。仅限同一构建、原生用户空间与兼容的直连 Vulkan 驱动。它只保存 Horizon 内的 Steam 会话。Android 系统、独立应用、Switch 和 KDE 桌面不在保存范围内。
- **先在游戏内存档**。快照至少需要 3 GiB 可用空间，实际占用可能大得多。写入中途失败也可能结束会话。恢复出画面后，旧快照会失效。升级前请先恢复并在游戏内存档。快照包含进程内存和登录状态，保存在本机运行环境中，不要分享或迁移该目录。
- **NPU 辅助插帧** 在游戏的插帧菜单先选择 LSFG，再打开 NPU。需要自己安装支持的 Lossless Scaling，设备还需要可用的骁龙 DSP 通道。NPU 分担运动估计，会增加一帧延迟。检测失败时可查看原因，继续使用 GPU 模式或选择内置 ZeroFG。包内没有商业 DLL。
- **功耗调节** 在会话侧栏的「功耗调节」中查看设备可提供的温度、电池与频率读数。普通 Android 设备默认只读。可用的 Root 环境、支持的 CPU/GPU 频率节点和恢复机制均可用，且用户主动授权并开启后，才能应用频率限制。预算控制频率上限，无法精确设置瓦数。可选择游戏单独配置、目标帧率、菜单和熄屏节能。风扇选项仅在能识别受支持的硬件时出现。恢复原始设置或结束会话将尝试还原。不要与其他调频工具同时接管同一设备。
- **验证范围** 本地编译和自动测试不能验证真机上的快照恢复、DSP 负载、温升与频率恢复。OPPO Pad 3 Pro 仍待实测。

重新同步时使用 `tools/release/stage_horizon_ime.py` 和上述版本的官方 APK，脚本校验发行包后提取拼音、Fossilize、快照程序、配套预加载库及 DSP 模块。ZeroFG 使用源码包内固定的 1e4b887c 版本，随合成器离线构建。
### 其他上游功能

- **Steam 中文输入与桌面快捷方式** 取自 [DroidDeck 0.8.0085](https://github.com/Droid-Deck/DroidDeck/releases/tag/0.8.0085)。已有系统 ibus-pinyin 的环境继续使用原有安装。内嵌引擎需要 Linux 环境有 IBus。未能启动引擎时会记录日志并继续启动 Steam。宿主基线和 Gamescope、Vulkan 桥保留现有配套版本。
- **Peanuts Native 0.2.0** 已核对[官方 APK](https://github.com/igawa6/peanuts-native/releases/tag/v0.2.0-1) 的签名、版本码 200000 和导出入口，仍由系统安装并管理应用数据。
- **DroidDeck** 运行组件继续由 ComponentsManager 管理。源码功能按当前采用的 **0.7.11** 与官方 Release 比较获取提交，并显示上游 PR。已适配的 [#3484](https://github.com/Droid-Deck/DroidDeck/pull/3484) 可选择加入会话诊断中的固件构建时间。其他提交可进 Dev Harness 请 Agent 判断适配方式。Manifest、原生代码及 Gradle 变更走完整 APK 构建。

## 选装上游组件

- **DroidDeck** 在「更新 → 可选上游组件」打开组件管理，导入兼容的 `.wcp`，再选择要应用到的 Proton 或游戏。可重新选原组件。
- **nx2Arm** 在同一入口导入适配内置工具版本的官方兼容配置 ZIP。启用成功后可切回上一份配置，已登记游戏与存档仍在原目录。
- **上游代码功能** 在匹配版本的 Horizon 源码中合入所需提交，然后按 [Dev Harness 与 Lab 构建](lab-builds.md) 编译和启用。更新页会显示待启用和已保存的 Lab 构建，也可以停用当前 Lab。
