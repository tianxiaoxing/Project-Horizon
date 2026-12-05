# Project Horizon

Project Horizon 是给 Android 手机和平板做的游戏桌面。它在 DroidDeck 的基础上整理了游戏与应用入口，并集成了 nx2Arm 的 Nintendo Switch 游戏转译工具。

- 首页按平台查看最近游玩和收藏，侧栏顺序可调整。可以将 Horizon 设为 Android 默认主屏幕应用。
- 在 PC 页游玩 Steam、进入 KDE 桌面或打开游戏商店。「Steam 网页加速」可调用瓦特工具箱处理商店和社区网页。游戏文件使用 Steam 原有的下载线路。
- 在设备上转译兼容的 Switch 游戏并收入统一游戏库。使用者需自行提供有权使用的游戏及本地授权文件。
- Dev Harness 提供 Codex、Claude、OpenCode 和 DeepSeek API 入口。构建需要对应源码和本地工具链，各服务按自身方式认证。

- 启动器支持统一尺寸的游戏封面，以及铺满启动器的图片和视频壁纸。启用壁纸时，主要界面面板使用半透明底色；视频支持循环播放、可选声音和跳过首尾黑场。详见 [图片与动态壁纸使用说明](docs/horizon-wallpapers.md)。
- 更新页支持 GitHub 稳定版和预览版渠道、上游组件选装和回退。详见 [更新与回退](docs/horizon-updates.md)。

## 当前版本与下载

当前源码版本为 **3.2.0.25**（Android `versionCode 25`）。2026 年 12 月 4 日已发布以下两个渠道：

| 渠道 | 发布版本 | 说明 |
| --- | --- | --- |
| 稳定版 | [v3.2.0.25](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.25) | 推荐日常使用，GitHub 普通发布。 |
| 预览版 | [v3.2.0.25-preview](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.25-preview) | 用于跟随预览渠道，GitHub 预发布。 |

本次两个渠道提供同名安装包 `Project-Horizon-3.2.0.25-arm64.apk`，发布说明列出的 APK SHA-256 相同。源码提交标题中的 preview 不代表稳定版尚未发布。已安装同签名的 3.2.0.24 用户，可在「更多 → 更新」选择对应渠道，或从发布页下载 APK 覆盖安装。

安装目标为 Android 8.0（API 26）及以上的 ARM64 设备。ARM64 骁龙设备是目前的测试重点，已在 OPPO Pad 3 Pro 上使用。其他设备、游戏和驱动的兼容性仍在验证。

## 3.2.0.25 更新内容

- 图片和视频壁纸从内容区扩展到整个启动器，包括横屏侧栏与竖屏底部导航。首页、游戏库、设置等主要面板使用半透明底色，提高壁纸的可见度，同时保留文字和焦点提示。
- 视频循环预先缓冲下一轮。在「设置 → 启动器 → 外观」中选择视频后，可点击「跳过首尾黑场」，也可随时「恢复完整播放」。仅调整播放范围，不修改原视频。
- 启动游戏、进入 Linux 桌面或离开启动器时，动态壁纸停止播放并释放播放器；回到启动器后重新播放，避免持续占用游戏运行所需的解码资源。
- 桌面卡片统一图标大小和标题行高，使应用与桌面入口的布局更整齐。

发布说明记录了 OPPO Pad 3 Pro 上的首尾黑场检测、游戏启动时释放壁纸解码器及返回后恢复播放验证。短片循环已去除检测到的黑场，但个别音频接点仍有短暂间隔，不保证所有视频完全无缝循环。详见 [3.2.0.25 发布说明](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.25)。

## 从源码开始

```bash
git clone --recurse-submodules https://github.com/tianxiaoxing/Project-Horizon.git
cd Project-Horizon
```

此版本公开 Android 应用源码、运行时补丁和构建脚本。完整测试 APK 还需要另外准备 Linux、nx2Arm 及可选瓦特运行时构建输入。工具链版本、构建命令和目前的可复现范围见 [构建说明](docs/horizon-source-build.md)。使用入口见 [游戏库说明](docs/horizon-game-library.md)。现有构建说明以 3.2.0.24 源码快照为基准；3.2.0.25 不据此宣称已在空白主机上完整重建。

## 致谢与许可

Horizon 的前端与 Linux/Steam 集成基于 [DroidDeck](https://github.com/Droid-Deck/DroidDeck/tree/4349563fd10a3035810552c846f9348c3fc604ea)，Switch 转译集成了 [nx2Arm v0.4.1-alpha06](https://github.com/zFitness/nx2androidX/tree/v0.4.1-alpha06)，可选网页加速由 [Watt Toolkit 3.3.0](https://github.com/BeyondDimension/SteamTools/tree/3.3.0) 提供。

仓库许可见 [GPL-3.0](LICENSE)。nx2Arm 保留其 [GPL-3.0-or-later 通知](app/src/debug/assets/horizon/sx/NOTICE.md)和[第三方许可](app/src/debug/assets/horizon/sx/THIRD_PARTY_NOTICES.md)。其他组件保留各自的许可。Steam 与 Nintendo Switch 的商标归各自权利人所有。
