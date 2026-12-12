# Project Horizon 更新与回退

「更多 → 更新」从 [Project Horizon Releases](https://github.com/tianxiaoxing/Project-Horizon/releases) 查询版本。在更新页可选择稳定版或预览版，并通过 Android 安装器确认覆盖安装。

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

### 其他上游功能

- **Steam 中文输入与桌面快捷方式** 取自 [DroidDeck 0.8.0085](https://github.com/Droid-Deck/DroidDeck/releases/tag/0.8.0085)。已有系统 ibus-pinyin 的环境继续使用原有安装。内嵌引擎需要 Linux 环境有 IBus。未能启动引擎时会记录日志并继续启动 Steam。宿主基线和 Gamescope、Vulkan 桥保留现有配套版本。
- **Peanuts Native 0.2.0** 已核对[官方 APK](https://github.com/igawa6/peanuts-native/releases/tag/v0.2.0-1) 的签名、版本码 200000 和导出入口，仍由系统安装并管理应用数据。
- **DroidDeck** 运行组件继续由 ComponentsManager 管理。源码功能按当前采用的 **0.7.11** 与官方 Release 比较获取提交，并显示上游 PR。已适配的 [#3484](https://github.com/Droid-Deck/DroidDeck/pull/3484) 可选择加入会话诊断中的固件构建时间。其他提交可进 Dev Harness 请 Agent 判断适配方式。Manifest、原生代码及 Gradle 变更走完整 APK 构建。

## 选装上游组件

- **DroidDeck** 在「更新 → 可选上游组件」打开组件管理，导入兼容的 `.wcp`，再选择要应用到的 Proton 或游戏。可重新选原组件。
- **nx2Arm** 在同一入口导入适配内置工具版本的官方兼容配置 ZIP。启用成功后可切回上一份配置，已登记游戏与存档仍在原目录。
- **上游代码功能** 在匹配版本的 Horizon 源码中合入所需提交，然后按 [Dev Harness 与 Lab 构建](lab-builds.md) 编译和启用。更新页会显示待启用和已保存的 Lab 构建，也可以停用当前 Lab。
