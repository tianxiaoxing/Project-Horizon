# Project Horizon

Project Horizon 是给 Android 手机和平板做的游戏桌面。它在 DroidDeck 的基础上整理了游戏与应用入口，正式版提供内置 nx2Arm 和可选装的 Peanuts Native，并支持 nx2Arm 固定目录直读、独立副本恢复和内置 HNR 0.40 实验入口。

**[Horizon 主线下载与更新](#android-下载与更新)** · [主线更新记录](#更新记录)

> **[Horizon Native Runtime（HNR）](https://github.com/tianxiaoxing/Project-Horizon/tree/hnr) · Android 实验支线**
>
> HNR 可独立安装，无需先安装 Horizon。添加本地游戏目录后，点按封面即可启动兼容的 Switch 游戏（XCI、NSP），用虚拟手柄或实体手柄操作。游戏画面由手机或平板通过 Vulkan 渲染。
>
> **[下载 HNR 0.40-test APK](https://github.com/tianxiaoxing/Project-Horizon/releases/download/hnr-v0.40-test/HNR-0.40-test.apk)** · [版本说明](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/hnr-v0.40-test) · [历史版本](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/hnr-archive-0.1-0.39)

- 首页按平台查看最近游玩和收藏，侧栏顺序可调整。可以将 Horizon 设为 Android 默认主屏幕应用。
- 在 PC 页游玩 Steam、进入 KDE 桌面或打开游戏商店。「Steam 网页加速」可调用瓦特工具箱处理商店和社区网页。游戏文件使用 Steam 原有的下载线路。
- 在设备上转译兼容的 Switch 游戏并收入统一游戏库。使用者需自行提供有权使用的游戏及本地授权文件。
- Dev Harness 提供 Codex、Claude、OpenCode 和 DeepSeek API 入口。构建需要对应源码和本地工具链，各服务按自身方式认证。
- 启动器支持统一尺寸的游戏封面，以及铺满启动器的图片和视频壁纸。启用壁纸时，主要界面面板使用半透明底色；视频支持循环播放、可选声音和跳过首尾黑场。详见 [图片与动态壁纸使用说明](docs/horizon-wallpapers.md)。
- 更新页支持 GitHub 稳定版和预览版渠道、上游组件选装和回退。详见 [更新与回退](docs/horizon-updates.md)。

## Android 下载与更新

**[3.2.0.38 正式版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.38)** 支持 Android 8.0 及以上 ARM64 设备。首次安装请[下载 APK](https://github.com/tianxiaoxing/Project-Horizon/releases/download/v3.2.0.38/Project-Horizon-3.2.0.38-arm64.apk)。已安装用户可从「更多 → 更新」选择「稳定版」检查更新。

**[3.2.0.39 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.39-preview)** 新增 nx2Arm 镜像和倒置校正、Eden 原文件入口及可筛选的兼容记录，适配联想 Y700 三代掌机布局，优化手柄操作和内嵌 HNR 图形缓存。[下载预览版 APK](https://github.com/tianxiaoxing/Project-Horizon/releases/download/v3.2.0.39-preview/Project-Horizon-3.2.0.39-arm64.apk)，或从「更多 → 更新」切换到预览版。[查看操作说明](docs/horizon-switch-compatibility.md)。安装后无法直接覆盖降级。

3.2.0.38 正式版与 [3.2.0.38 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.38-preview) 使用同一份签名 APK，已安装该预览版的用户无需重装。升级前请先恢复需要保留的 Steam 快照，在游戏内存档并结束会话。

| 版本与下载 | 本版主要变化 |
| --- | --- |
| [3.2.0.39 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.39-preview) | nx2Arm 按副本校正画面和触控，Eden 只读打开原文件，新增兼容记录、Y700 三代适配及快捷菜单版本显示。 |
| [3.2.0.38 正式版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.38) · [预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.38-preview) | nx2Arm 分组并行迁移、按需加载大型运行文件，删除游戏时可分别保留存档和配置。 |
| [3.2.0.37 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.37-preview) | 修复 nx2Arm 备份无法重新导入的问题，支持恢复为独立副本、分组粘贴恢复码和临时改用应用内存储。 |
| [3.2.0.36 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.36-preview) | nx2Arm 固定目录直读、旧游戏迁移、重装后接入原目录，含 HNR 实验入口和组件更新。 |
| [3.2.0.34 正式版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.34) | 按 Start 打开快捷菜单，新增 5 英寸掌机预设、外接屏缩放和安全边距，改进运行环境管理、下载续传和故障修复。 |
| [3.2.0.33 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.33-preview) | 新增沉浸式首页和手柄校准，优化 Steam 中文封面、首页流畅度和检测状态。 |
| [3.2.0.31 正式版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.31) | 手机默认横屏、6 / 7 英寸掌机布局、手柄导航和 16 KB 音频库对齐修复。 |
| [3.2.0.29 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.29-preview) | Steam 会话快照、骁龙 NPU 辅助插帧、ZeroFG 和默认只读的功耗面板。 |
| [3.2.0.28 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.28-preview) | nx2Arm Edge、原生移植目录、Steam 攻略与着色器预编译、Winlator 手柄布局和设置搜索历史。 |
| [3.2.0.27 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.27-preview) | 手机横屏布局、游戏详情快捷操作、nx2Arm 基础环境升级、Steam 拼音与快捷方式。 |
| [3.2.0.26 正式版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.26) | Switch 双运行环境、上游组件中心和 Steam 系统按键修复。与原 3.2.0.26 预览包相同。 |

**使用快照前请先在游戏中存档。** 保存会结束 Steam 会话，至少预留 3 GiB。快照仅限同一构建。NPU 需要兼容的骁龙 DSP 和已安装的 Lossless Scaling，调频需要设备支持和用户授权。上述功能仍需真机验证。详见[更新指南](docs/horizon-updates.md)。

## 更新记录

### 3.2.0.38 正式版

- **精简占用**　新迁移或重新接入的直读游戏按需加载大型模块，已有直读游戏点「精简占用」即可。保持原索引和恢复码不变。正常退出或导出后回收相同的临时文件。
- **迁移与校验**　分组并行写入和回读，核验完成后才切换位置。迁移过程中仍需额外空间。
- **删除游戏**　打开内置 nx2Arm 游戏库，在卡片删除已编译游戏。默认保留存档和配置，同编号副本共享的存档受保护。直读目录默认保留，需单独勾选才能清理。[操作说明](docs/horizon-game-library.md#删除已编译游戏)

### 3.2.0.37 预览版

- **重新导入游戏**　选择自己的 .hznx 后，勾选「恢复为独立副本」并点「恢复副本」。新卡片标有「备份恢复」，原游戏和存档保留。需要额外空间，存档单独恢复。默认仍会防止重复导入。
- **恢复码与存储位置**　支持带空格、换行和短横线的 32 位恢复码。启用固定目录直读后，也可单次选择恢复到应用内。详见[恢复步骤](docs/horizon-game-library.md#转换结果备份与恢复)。
- **实测**　在 OPPO Pad 3 Pro 上用 .36 导出的约 6.85 GB 备份，分别测试了恢复独立副本和没有本机校验记录时凭码恢复，两次均已进入游戏场景。199 项自动化测试通过。

### 3.2.0.36 预览版

- **固定目录直读**　在 Switch 的内置 nx2Arm 游戏库打开「环境设置」，选择直读目录。新游戏转换后从本机或 SD 卡读取 RomFS 和 DLC。原生运行库、模块、设置和存档留在应用内。Android 11 及以上需要手动允许管理所有文件。普通备份模式无需这项权限。
- **旧游戏迁移**　游戏卡片点「移到固定目录」。首次移动需要临时空间，逐文件校验成功后清理内部资源副本。旧 XCI 和已有备份不会自动删除。
- **重装接入**　请单独保存直读恢复码、备份存档并保留整个游戏目录。在「接入目录 / 恢复备份」选择目录中的`Horizon.hzdir`。原有 .hznx 备份可直接展开到固定目录。详见[固定目录直读指南](docs/horizon-game-library.md#固定目录直读)。
- **验证范围**　177 项自动化测试通过，包括模拟迁移、目录断开与重接、文件内容校验和小屏入口。大型游戏、SD 卡读速和 HNR 出帧尚未实机验证。

#### 一并发布的 3.2.0.35 功能

- **内置 HNR 0.40**　在 Switch 运行环境导入个人运行资料和固件后，可添加 XCI / NSP 原文件，跳过 nx2Arm 预转换。HNR 需保留原文件，存档独立。同一游戏可切换 HNR、nx2Arm、花生入口。
- **备份与恢复**　可将已转换的游戏导出为 .hznx 并恢复，支持固定目录自动备份。备份验证后，可自行确认删除符合条件的原 XCI。已关联 HNR 的原文件受保护。
- **上游组件**　修复花生四段版本号识别，支持 0.2.2.1。PC 运行环境与商店组件分别显示更新信息。

### 3.2.0.34 正式版

- **快捷菜单**　在启动器按 Start、F10 或长按导航标签。可恢复会话、打开手柄校准、调节全屏和壁纸声音。沉浸式首页选中封面后，X 启动、A 查看详情、Y 切换收藏。修复返回时焦点丢失，改进扳机行程显示和会话菜单的摇杆校准。
- **掌机与外接屏**　新增 5 英寸预设，支持手选 5、6、7 英寸布局。独立外接屏可单独调节缩放和安全边距。详见[快捷菜单与掌机设置](docs/horizon-game-library.md#快捷菜单)。
- **运行环境与修复**　从快捷菜单或更新页检查 PC 运行环境，分别启停 nx2Arm 和花生，重新授权原游戏目录。下载中断后可在满足续传条件时重试，完整缓存通过校验即可复用。详见[运行环境与修复](docs/horizon-updates.md#运行环境与修复)。
- **验证范围**　453 项自动化测试通过。手机、掌机及电视布局用模拟窗口验证，仍需在奥丁掌机和外接电视上实测。

### 3.2.0.33 预览版

本次合并发布两轮 Android 更新，安装 3.2.0.33 即可。详见[沉浸式首页与手柄检测](docs/horizon-game-library.md#沉浸式首页与手柄检测)。

- **3.2.0.32 新增**　沉浸式首页支持横向选游戏、按平台切换最近游玩和收藏，保留经典布局和自定义壁纸。手柄检测页可查看双摇杆原始输入和校准输出，检查扳机与按键，按设备保存中心点、死区和灵敏度。
- **3.2.0.33 优化**　优先读取 Steam 本地缓存中符合当前语言的横幅和封面，改善小图标模糊和竖版标题裁切。减少首页重复绘制，改进游戏库缓存替换。修复转动摇杆时仍显示「待检测」的问题，单独显示检测状态和上次按键。
- **平板实测**　OPPO Pad 3 Pro 搭配北通阿修罗 2 Pro+ 星闪版（Switch Pro 模式），在 Steam《护核纪元》里验证四向移动和松手回中。

### 3.2.0.31 正式版

从 3.2.0.26 正式版升级时，也会获得下方 3.2.0.27 至 3.2.0.29 预览版的更新。本版还包括手机和掌机的界面调整，以及音频兼容性修复。

- **手机横屏**　新装默认横屏，升级保留原来的屏幕方向。调整侧栏、游戏封面和平台标签，改善深色背景上的标题对比度。小屏没有最近游玩和收藏时，首页先展示当前分类里的前六款游戏。
- **掌机模式**　在「设置 → 启动器 → 此设备」里选自动识别、6 英寸、7 英寸或关闭。按机型名识别 AYN Odin，Portal 默认用 7 英寸预设。自动缩放会结合可用空间调整字号和控件。
- **手柄操作**　L2 / R2 换栏目，L1 / R1 换筛选或标签。掌机模式支持首尾循环，默认使用手柄键盘搜索，保留手动设置。
- **应用兼容性**　沿用 PulseAudio 13.0，重编 6 个音频库和 5 个模块，修复 16 KB 内存页对齐问题，打包时同步检查。

OPPO Find X9 Ultra 卫星通信版（4 KB 内存页）已实测覆盖安装、横屏启动及音频输出路径，启动时未再出现兼容性提示。6 / 7 英寸 16∶9 布局经过模拟检查，奥丁实体按键和原生 16 KB 系统仍待真机验证。

详见[手机与奥丁掌机设置](docs/horizon-game-library.md#手机与奥丁掌机)。

### 3.2.0.29 预览版

相较 3.2.0.28，这一版将三项会话功能接入 Horizon 现有界面，无需另装 DroidDeck。

- **Steam 整机会话快照**。在 PC 运行环境页启用，重新启动 Steam 后，从侧栏「会话」选择「保存并退出」。回到 PC 页可按时间和大小选择恢复或删除。只保存 Horizon 内的 Steam 和游戏进程，要求同一构建、原生用户空间和兼容的直连 Vulkan 驱动。
- **插帧**。新增内置 ZeroFG。选择 LSFG 后，可在支持的骁龙设备上启用 NPU 辅助运动估计，按游戏保存设置。LSFG 需要自行安装兼容的 Lossless Scaling，NPU 模式会增加一帧延迟。
- **功耗调节**。会话侧栏新增温度、频率和电池读数。默认仅监测，支持的设备在主动授权 Root 并开启后，可设置目标帧率、频率上限和熄屏节能。退出会话时尝试还原原值。

**快照仍在试验阶段。** 请先在游戏内存档，至少预留 3 GiB 可用空间，实际占用可能更大。保存失败也可能结束会话，恢复后原快照失效。快照含进程内存和登录状态，请勿分享。更新前先恢复并存档。

本地回归测试通过 259 项，Windows 符号链接用例跳过 1 项。快照恢复、DSP 性能和设备调频还需真机验证。

### 3.2.0.28 预览版

相较 3.2.0.27，这一版增加了游戏查找、手柄布局和 Switch 转译选项。

- **原生移植目录**。在「PC → 原生移植」查看项目和数据要求，按本机 Steam 游戏筛选。受支持的项目可在核对版本和签名后下载安装。
- **Steam 游戏详情**。可查看攻略、ProtonDB 兼容性资料和本地游玩时长。PC 运行环境页新增着色器预编译，可手动准备或选择空闲时自动处理，需要兼容驱动和可用的管线记录。
- **手柄布局**。支持导入 Winlator 的 `.icp` 文件，也能先预览社区方案再选用。设置页增加可清空的搜索历史。
- **nx2Arm Edge**。转换任务可以选择基础版或 Edge。同一游戏的不同构建可以分别启动，遇到兼容问题可继续使用基础版。

本次补发的是原始 Android 安装包。对应标签的源码依据保留的构建输入和版本差异整理，未验证逐字节复现。请在下方下载 APK，源码压缩包不能直接安装。

### 3.2.0.27 预览版

相较 3.2.0.26，这一版重点改善手机横屏操作和中文输入。

- **手机横屏**。游戏列表和平台切换优先显示，添加、导入、绑定等操作收进「管理游戏」。详情页优先显示启动、返回和收藏，减少小屏滚动。
- **Switch 转译**。内置 nx2Arm 基础环境更新到 v0.5.0-alpha01，并提供可选的离线兼容配置，保留基础配置切换入口。
- **Steam 拼音与快捷方式**。接入 DroidDeck 0.8.0085 的拼音引擎和 Linux 环境内的快捷方式修复。中文输入需要运行环境支持 IBus。

本次补发的是原始 Android 安装包。对应标签的源码依据保留的构建输入和版本差异整理，未验证逐字节复现。请在下方下载 APK，源码压缩包不能直接安装。

### 3.2.0.26 正式版

从 3.2.0.25 升级的用户，这次可以给同一款 Switch 游戏选择不同的运行环境，也能在更新页集中管理组件。

- **Switch 双环境**。内置 nx2Arm 和选装的 Peanuts Native（花生）可分别启用。授权花生的 Frontend 目录后，相同 Title ID 的游戏可以合并到一张卡片，支持选择本次入口或设置常用入口。
- **组件更新**。「更多 → 更新」集中显示本体、花生、nx2Arm、DroidDeck 组件和 Lab 构建入口。本版内置 nx2Arm 仍为 alpha06，独立应用单独管理。
- **Steam 系统按键**。修复辅助组件安装和按键中继连接。OPPO Pad 3 Pro 的 Steam 首页已验证 Win 键和 Alt+Tab 送达会话。首次登录时 Alt+Tab 仍可能由 Android 接收。设置为默认主屏幕后，手柄主页键可打开 Steam 菜单。

本次将原 3.2.0.26 预览包转为正式版，APK 逐字节一致。已安装同版本的用户无需重装。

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

此版本公开 Android 应用源码、运行时补丁和构建脚本。完整 APK 还需要另外准备 Linux、nx2Arm 及可选瓦特运行时构建输入。工具链版本、构建命令和目前的可复现范围见 [构建说明](docs/horizon-source-build.md)。使用入口见 [游戏库说明](docs/horizon-game-library.md)。3.2.0.27 和 3.2.0.28 为历史安装包，源码按版本差异整理。

## 致谢与许可

Horizon 的前端与 Linux/Steam 集成基于 [DroidDeck](https://github.com/Droid-Deck/DroidDeck/tree/4349563fd10a3035810552c846f9348c3fc604ea)，功能更新参考 [DroidDeck 0.8.0085](https://github.com/Droid-Deck/DroidDeck/releases/tag/0.8.0085)。Switch 转译在 3.2.0.26 使用 [nx2Arm v0.4.1-alpha06](https://github.com/zFitness/nx2androidX/tree/v0.4.1-alpha06)，从 3.2.0.27 起使用 [nx2Arm v0.5.0-alpha01](https://github.com/zFitness/nx2arm/releases/tag/v0.5.0-alpha01)，可选网页加速由 [Watt Toolkit 3.3.0](https://github.com/BeyondDimension/SteamTools/tree/3.3.0) 提供。

仓库许可见 [GPL-3.0](LICENSE)。nx2Arm 保留其 [GPL-3.0-or-later 通知](app/src/debug/assets/horizon/sx/NOTICE.md)和[第三方许可](app/src/debug/assets/horizon/sx/THIRD_PARTY_NOTICES.md)。其他组件保留各自的许可。Steam 与 Nintendo Switch 的商标归各自权利人所有。
