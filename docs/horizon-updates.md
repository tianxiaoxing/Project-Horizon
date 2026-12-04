# Project Horizon 更新与回退

「更多 → 更新」从 [Project Horizon Releases](https://github.com/tianxiaoxing/Project-Horizon/releases) 查询版本。在更新页可选择稳定版或预览版，并通过 Android 安装器确认覆盖安装。

## 发布应用更新

使用 Project Horizon 现有包名和签名。给每次发布分配递增的 Android `versionCode`。例如 `versionCode 24` 对应 `3.2.0.24`，安装包文件名为 `Project-Horizon-3.2.0.24-arm64.apk`。

- 标签 `v3.2.0.24` 加普通发布对应稳定版。
- 同一命名规则配合 GitHub 的预发布标记，或带 `-preview` 的标签，对应预览版。
- 带 `-recovery` 的标签对应恢复包。需要退回旧行为时，使用已验证的旧代码构建恢复包，检查它能读取新版本留下的数据，再用高于待恢复版本的 `versionCode` 发布。恢复包使用同样的 APK 命名规则。

下载时检查 GitHub 提供的 SHA-256、大小和版本号。Android 确认覆盖安装后沿用原有应用数据。本地导入也接受同包名、同签名且 `versionCode` 不低于已安装版本的恢复 APK。

## 选装上游组件

- **DroidDeck** 在「更新 → 可选上游组件」打开组件管理，导入兼容的 `.wcp`，再选择要应用到的 Proton 或游戏。可重新选原组件。
- **nx2Arm** 在同一入口导入适配内置工具版本的官方兼容配置 ZIP。启用成功后可切回上一份配置，已登记游戏与存档仍在原目录。
- **上游代码功能** 在匹配版本的 Horizon 源码中合入所需提交，然后按 [Dev Harness 与 Lab 构建](lab-builds.md) 编译和启用。更新页会显示待启用和已保存的 Lab 构建，也可以停用当前 Lab。
