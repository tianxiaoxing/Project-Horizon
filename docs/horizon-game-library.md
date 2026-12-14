# Project Horizon 游戏库

## 手机与奥丁掌机

新安装的启动器默认自动横屏，可在「设置 → 启动器 → 启动器方向」改为固定横屏、反向横屏、跟随设备旋转或竖屏。覆盖更新保留已有选择。游戏会话单独设置方向。

「设置 → 启动器 → 此设备 → 掌机模式」默认通过机型名识别 AYN Odin 系列。识别到 Portal 时选用 7 英寸布局，其他奥丁机型按 6 英寸处理。也可手动选择「6 英寸掌机」「7 英寸掌机」或「关」。这些选项是布局预设，不会修改设备显示设置。

「应用缩放」选自动时，启动器会按横屏窗口的可用尺寸放大文字和控件，最高 150%。例如同为 960 × 540 dp 的窗口，6 英寸档使用 125%，7 英寸档使用 115%。屏幕较矮时维持 100%，以免按键被遮住。原来手动设过缩放的用户可以改回「自动」。横屏尺寸足够时，底部会显示按键提示。

- L2 / R2 切换主栏目，掌机模式下可从末尾绕回首页。
- L1 / R1 切换首页与游戏库的筛选项，或在 Android、Switch、PC 内换标签。方向键移动焦点，A 确认，B 返回。游戏内沿用各自的手柄映射。
- 掌机模式下搜索默认用手柄键盘。已手动设置过「手柄键盘」的用户保留原选择。

小屏上没有最近游玩和收藏时，首页会显示当前分类已入库的前六款游戏。有记录后恢复最近游玩和收藏。

Android 横屏手机上，平台切换和游戏列表优先占用屏幕。按**管理游戏**展开添加、导入、绑定等操作。列表和工具栏一起滚动。进入详情时，启动、返回、收藏位于封面和说明之前。

## 在 PC 页查找原生移植版

打开 **PC → 原生移植 → 加载目录**。首次加载需要网络，之后先读取本地缓存。选择 **本机 Steam** 可查看按编号或标题匹配的项目。核对原作、版本和数据要求后选择下载安装，按项目说明提供自己的游戏文件。支持的移植版可以直接启动，签名不符时停止内置更新。

Steam 游戏详情和会话菜单的单个游戏配置中可以展开 **Steam 攻略与兼容性**，查看热门指南、成就、地图和兼容性资料。指南原文由系统浏览器打开。ProtonDB 评级来自其他设备，实际表现以本机为准。

在控制器的已保存布局页选 **社区**，预览 Winlator 布局后选用，或直接导入本地 `.icp` 文件。设置搜索结果下可重新使用最近选过的搜索词，也可以清空记录。

## Switch 双运行环境

打开 **Switch → 运行环境**。现有安装默认继续启用内置 nx2Arm，停用时保留已转换游戏、配置与存档。Peanuts Native 使用独立 APK，从同页检查官方版本并交给 Android 安装器确认。两个环境可分别启用或停用。

- **内置 nx2Arm → 导入游戏** 默认选基础版。选择 **Edge** 可用新一批图形和编译补丁转换这一次导入。已有转换结果不会被改写。需要回退时，从同一游戏的入口中选择已保留的基础版并设为默认。如果从未用基础版转换过，需要先用基础版转换一次。相同 Title ID 仍共用原有存档，测试前可从存档页备份。
- 在 Peanuts Native 中选 **设置 → 游戏库 → 添加目录 → Frontend**，再用 Horizon 的目录按钮授权同一文件夹。Peanuts Native 会为已构建的游戏写出小型 `.nutshell` 标记。Horizon 也可扫描选中目录直接包含的 `.nup`。文件名含 **[16 位 Title ID]** 的 NUP 可按同一 Title ID 与内置游戏归并。
- 单个可用入口直接启动。多个入口依次采用游戏详情设定的默认入口、全局偏好；若选择**每次询问**，启动时选一次。可在游戏详情清除单独的默认值。
- `.nutshell` 按 Title ID 交给 Peanuts Native，`.nup` 通过系统授权 URI 交给它。Peanuts Native 判断是否需要编译或补充配置，并管理自己的游戏与存档。Horizon 只扫描用户选中的共享目录。

## 安装与使用

`Project Horizon.apk` 面向 Android 8.0 及以上的 ARM64 设备。系统应用名称为 **Project Horizon**，包名为 `org.projecthorizon.integrated.p3.integration.frontend`。后续更新沿用此包名和现有签名，并递增版本号，以覆盖安装保留应用数据。

- 在**首页**切换全部游戏、Switch、Android、PC，最近游玩、继续游戏和收藏会随所选平台更新。
- **游戏库**可按全部、Switch、Android、PC 和收藏筛选，再按标题或平台 ID 搜索。游戏卡片以原名作为主标题，平台副标题显示在全平台游戏库。按平台浏览完整游戏列表时，可以直接打开侧栏对应的平台页。
- **Android** 默认展示游戏。从侧栏进入后，手柄焦点落在**游戏**标签，左右可切换**游戏**和**应用**。**PC** 下可切换**游戏**、**桌面与运行环境**和**游戏商店**。
- 打开 **PC → 游戏**，第一项**游玩 Steam**直接调用 Steam 的启动流程。**Steam 页面**可打开原有设置，手机上可先展开**管理游戏**，返回时回到 PC 游戏页。
- 在 Steam 会话中，默认按一次 Android 返回键打开 Horizon 会话菜单。选择右上角的**退出 Steam**并确认，即可结束会话并返回 Horizon。
- 浏览页通过**搜索**按钮打开输入。选择**确定**应用关键词，按手柄返回键取消本次输入。退出输入会回到搜索按钮，继续用方向键浏览。关键词显示在按钮上，可用旁边的**清除搜索**删除。
- 在**设置**或**更多**中打开**编辑标签页**，可调整主导航、排序和隐藏选项。应用默认横屏，可在设置中调整方向。
- 在 **Dev Harness** 选择 **DeepSeek**，安装 OpenCode 后填入 DeepSeek API Key。Dev Harness 与 KDE 终端共用 OpenCode 的安装和认证文件。[DeepSeek OpenCode 接入文档](https://api-docs.deepseek.com/quick_start/agent_integrations/opencode/)
- **Switch → 运行环境 → 打开游戏库 → 环境设置**可检查内置 nx2Arm v0.5.0-alpha01 的基础工具链。选择**启用内置配置**，按需导入 219 项官方配置，也可自行导入对应的 [rolling ZIP](https://github.com/zFitness/nx2arm/releases/tag/v0.5.0-alpha01)。启用后可切回上一份。旧游戏无需重新转换，配置条目数不代表可运行的游戏数。
- **启动 nx2Arm 导出 APK**。先在 Android 中安装已导出的游戏，打开 Horizon 的 **Switch** 分类，进入游戏详情并选择**开始游戏**。退出游戏后通常会回到 Horizon，也可通过 Android 的最近任务切回。
- **手动归类**。如果游戏未被识别，选择 **绑定已安装 APK → 归入 Switch**，再选对应 APK。可在**编辑信息**中补录 16 位十六进制 Switch Title ID。已有同平台同 Title ID 的游戏时，Horizon 会合并卡片及入口。只有能确认是同一个平台版本时才填写相同 ID。
- **连接 DroidDeck**。新建游戏时先选择游戏本身的平台。进入详情，选择**绑定 DroidDeck 游戏**并填入游戏启动链接或 Steam App ID。已在 DroidDeck 登记的 ARM64 Linux 游戏可以选 **nx2Arm Linux**。详情中的**打开 DroidDeck**会进入它的主界面，可用于版本较旧或尚未登记游戏的情况。
- **管理入口**。同一张卡可以保存多个入口。选择**设为默认**后，**开始游戏**使用这个入口，也可对其他可用入口选择**仅本次使用**。若已选入口不可用，可在详情中选择另一个。可分别设置收藏、封面、背景和描述。

## 数据与运行时

- nx2Arm 的独立导出可通过 `android.app.NativeActivity` 和 `android.app.lib_name=dmhost` 识别，应用名称与图标由 Android 提供。用户可自定义包名。Horizon 使用公开 Manifest 判断归类，Switch Title ID 可手填或来自内置移植包。[nx2Arm 发布说明](https://github.com/zFitness/nx2androidX/releases/tag/v0.4.1-alpha06) · [导出打包源码](https://github.com/zFitness/nx2androidX/blob/v0.4.1-alpha06/nxnative/dm/android/apk/mkapk.py)
- DroidDeck 直启用官方 `droiddeck://game/<id>` 接口。Horizon 能确认外部应用是否接收链接，实际游戏安装、启动和失败反馈由 DroidDeck 管理。[DroidDeck 前端集成接口](https://github.com/Droid-Deck/DroidDeck/blob/main/docs/frontend-integration.md)
- 统一库沿用现有内置 Switch 移植包及 PC 库、封面和收藏信息。旧自定义条目缺失平台信息时归入**全部游戏**，可手动设定平台。内置 Switch 的导入与存档管理可从 Switch 页进入，内置 PC 运行环境可从 PC 页进入。各运行时自行管理存档与配置。
- 外部游戏的时长按 Horizon 离开到再次进入前台估算。Android 回收进程时，可能只保留下次可读的最近游玩时间。HNR 与 Project Anywhere 的运行时标识供后续对接使用。

## 构建

使用交接说明中的 JDK 17、SDK API 34、Build Tools 35、NDK r27d、Gradle 8.10.2 和已准备的运行时输入。在现役源码目录运行 `./gradlew -PndkVersion=27.3.13750724 :app:assembleDebug` 构建 Project Horizon。当前 Windows 工作区复用已有的安装签名。其他构建机用 `-PhorizonSigningKeystore` 指向同一把密钥的文件。

用 `python3 tools/release/stage_nx2arm.py nx2arm-v0.5.0-alpha01.apk /临时输出/sx --profiles nx2arm-profiles-rolling-r1-cedaee93.zip` 准备内置 Switch 运行时。脚本分别校验 APK、基础配置元数据、rolling ZIP 和目录结构。将三个 `.pkg`、`build-id`、`profiles.json` 和可选的配置 ZIP 放入 `app/src/debug/assets/horizon/sx-builds/`，将 `libadrenotools.so` 放入 `app/src/debug/jniLibs/arm64-v8a/`，并将 `font/` 放入 `app/src/debug/assets/`。用 `python3 tools/release/stage_horizon_ime.py DroidDeck-0.8.0085.apk` 准备 Steam 输入资源和许可。更新运行时资源后按项目流程重新记录和验证 runtime_inputs。

本轮在 Windows 构建 Android 应用和 CMake 原生模块。Rust 商店引擎、MaliBridge 二进制及部分内置运行时资源复用了交接包中签名已核验的 R8 产物。APK 的签名、ARM64 架构、ZIP 对齐及运行时打包校验通过。早期 R8 产物有 7 个库采用 4 KiB 对齐。.30 的 Proot 加载器已对齐。.31 使用 [ARM64 音频重建脚本](../tools/aaudio-sink/rebuild_pulse.py) 重新编译 PulseAudio 13.0、libltdl、libsndfile 和 5 个配套模块。更新时沿用原有解包机制，无需清除数据。

## 手柄输入

Horizon 沿用 DroidDeck 前端的方向键和焦点导航。在 OPPO Pad 3 Pro 上，实测这只 Switch Pro 的左摇杆 Y 轴松手约为 `+0.5`，上推到底为 `0`，下推到底接近 `+1`。R11 仅在识别到 Switch Pro 报出对应的摇杆中点时校正轴值，让回中释放方向，十字键仍能逐步移动。其他手柄继续使用原有的 Android 输入路径。

## R13 验证记录

- 在 OPPO Pad 3 Pro 上通过 USB 原位更新。确认从 PC 游戏页直启 Steam 并出画，从 Steam 页面返回 PC 游戏页。会话菜单中取消退出时 Steam 继续运行，确认退出后会话服务结束，平板回到 PC 游戏页。
- 130 项定向测试通过，覆盖手柄确认启动、Steam 退出确认与取消、导航和游戏库回归。APK 的签名、ZIP 对齐和运行时打包检查通过。

## R12 验证记录

- **平板导航。** 在 OPPO Pad 3 Pro 上通过 USB 发送手柄按键。确认 Android 后焦点落在游戏标签，右键切到应用，下键进入应用区，上键回到标签，左键切回游戏。
- **搜索。** 验证确认搜索按钮才打开输入，按 B 取消后焦点回到搜索按钮。以已安装游戏的名称搜索并应用，核对结果与清除操作。设置页也通过打开搜索和按 B 返回的复测。
- **游戏名称。** 在游戏库和 Android 游戏页核对已安装游戏的原名及其显示对比度。全平台游戏库以副标题标出平台。
- **81 项定向测试通过。** 覆盖焦点、导航、搜索确认与取消、手势选择器、商店及设置索引等。原位更新和 APK 的签名、ZIP 对齐、运行时包检查通过。

## R11 验证记录

- **OPPO Pad 3 Pro，Android 16。** 通过 USB 原位更新预览版。用户在同一台设备和同一只实体手柄上对照了 DroidDeck 0.7.1，并确认 Horizon R11 的左摇杆和十字键上下均能移动侧栏焦点。
- **平板导航。** 确认首页平台标签在当前页切换，游戏库保留搜索和收藏，Android 的游戏与应用、PC 的桌面与运行环境及游戏商店均可进入并返回。更多仍可编辑标签页。
- **Android 15 模拟器。** 已有的 Switch 测试游戏同时出现在最近游玩和收藏。切到 Android 或 PC 后，两区均隐藏这张卡，切回 Switch 后两区均恢复。通过游戏详情直启导出 APK 样例，退出后返回 Horizon。
- **71 项定向测试通过。** 覆盖偏移轴回中、十字键释放、标准手柄路径、导航与游戏库回归。APK 通过签名、ZIP 对齐与运行时资源校验。另跑的内置 Win64 样例登记测试在 Windows 的 Robolectric 沙箱中遇到路径分隔符差异，APK 已核验包含对应样例。
- 真实 nx2Arm 游戏和外部 DroidDeck 单游戏直启、内置运行时出帧及 16 KiB 设备兼容性仍待对应环境验收。

## R9 验证记录

- **39 项定向测试通过。** 覆盖游戏身份与多入口、启动链接和快捷方式、PC 导入、收藏、内置 Switch 存档与 WebDAV。Debug APK 构建和 Release Kotlin 编译均通过。
- **Android 15 模拟器通过安装和操作验证。** 使用无游戏内容的 APK 样例，检查 nx2Arm 导出结构的自动归类、Android 原生游戏的发现和直启、方向键进入 Switch 分类、连续两次直启及退出返回、按 B 恢复卡片焦点、收藏、手动绑定和同平台 Title ID 合并。
- **DroidDeck 接口验证。** 模拟的 DroidDeck 前台收到指定的 `droiddeck://game/42`。切换默认入口后重启 Horizon，默认项仍在。移除接口样例后，Horizon 显示入口不可用，用户可直接改用已经安装的游戏 APK。替换预览 APK 后确认合并卡片、收藏与绑定数据仍可读取。
