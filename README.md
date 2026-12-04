# Project Horizon

Project Horizon 是给 Android 手机和平板做的游戏桌面。它在 DroidDeck 的基础上整理了游戏与应用入口，并集成了 nx2Arm 的 Nintendo Switch 游戏转译工具。

- 首页按平台查看最近游玩和收藏，侧栏顺序可调整。可以将 Horizon 设为 Android 默认主屏幕应用。
- 在 PC 页游玩 Steam、进入 KDE 桌面或打开游戏商店。「Steam 网页加速」可调用瓦特工具箱处理商店和社区网页。游戏文件使用 Steam 原有的下载线路。
- 在设备上转译兼容的 Switch 游戏并收入统一游戏库。使用者需自行提供有权使用的游戏及本地授权文件。
- Dev Harness 提供 Codex、Claude、OpenCode 和 DeepSeek API 入口。构建需要对应源码和本地工具链，各服务按自身方式认证。

- 启动器支持统一尺寸的游戏封面、图片和视频壁纸（声音可选），更新页支持 GitHub 发布渠道、上游组件选装和回退。详见 [更新与回退](docs/horizon-updates.md)。

当前源码版本为 **3.2.0.24**。ARM64 骁龙设备是目前的测试重点，已在 OPPO Pad 3 Pro 上使用。其他设备、游戏和驱动的兼容性仍在验证。

## 从源码开始

```bash
git clone --recurse-submodules https://github.com/tianxiaoxing/Project-Horizon.git
cd Project-Horizon
```

此版本公开 Android 应用源码、运行时补丁和构建脚本。完整测试 APK 还需要另外准备 Linux、nx2Arm 及可选瓦特运行时构建输入。工具链版本、构建命令和目前的可复现范围见 [构建说明](docs/horizon-source-build.md)。使用入口见 [游戏库说明](docs/horizon-game-library.md)。

## 致谢与许可

Horizon 的前端与 Linux/Steam 集成基于 [DroidDeck](https://github.com/Droid-Deck/DroidDeck/tree/4349563fd10a3035810552c846f9348c3fc604ea)，Switch 转译集成了 [nx2Arm v0.4.1-alpha06](https://github.com/zFitness/nx2androidX/tree/v0.4.1-alpha06)，可选网页加速由 [Watt Toolkit 3.3.0](https://github.com/BeyondDimension/SteamTools/tree/3.3.0) 提供。

仓库许可见 [GPL-3.0](LICENSE)。nx2Arm 保留其 [GPL-3.0-or-later 通知](app/src/debug/assets/horizon/sx/NOTICE.md)和[第三方许可](app/src/debug/assets/horizon/sx/THIRD_PARTY_NOTICES.md)。其他组件保留各自的许可。Steam 与 Nintendo Switch 的商标归各自权利人所有。
