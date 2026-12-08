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
- **nx2Arm** [alpha07](https://github.com/zFitness/nx2arm/releases/tag/v0.4.1-alpha07) 提供独立 Android APK、带配置的 ARM64 Linux AppImage 与清单，以及独立 Profile ZIP。alpha07 的 APK 新增 `assets/configs/edge`，内含编译和原生宿主补丁。当前 alpha06 的集成脚本只提取其配套的编译环境和工具，alpha07 的构建包需要一起验证。Horizon 保留 alpha06 的已验证工具链和原生宿主，兼容配置仍可版本化切换和回退。alpha07 的完整安装走官方 APK，内置环境要升级需要重新构建并验证 Horizon。
- **DroidDeck** 运行组件继续由 ComponentsManager 管理。源码功能按当前采用的 **0.7.11** 与官方 Release 比较获取提交，并显示上游 PR。已适配的 [#3484](https://github.com/Droid-Deck/DroidDeck/pull/3484) 可选择加入会话诊断中的固件构建时间。其他提交可进 Dev Harness 请 Agent 判断适配方式。Manifest、原生代码及 Gradle 变更走完整 APK 构建。

## 选装上游组件

- **DroidDeck** 在「更新 → 可选上游组件」打开组件管理，导入兼容的 `.wcp`，再选择要应用到的 Proton 或游戏。可重新选原组件。
- **nx2Arm** 在同一入口导入适配内置工具版本的官方兼容配置 ZIP。启用成功后可切回上一份配置，已登记游戏与存档仍在原目录。
- **上游代码功能** 在匹配版本的 Horizon 源码中合入所需提交，然后按 [Dev Harness 与 Lab 构建](lab-builds.md) 编译和启用。更新页会显示待启用和已保存的 Lab 构建，也可以停用当前 Lab。
