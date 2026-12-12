# HNR 0.19 · Android 桌面和第三方程序

## 安装与使用

覆盖安装同签名的 0.18 后打开 HNR。横屏桌面支持方向键、触屏横向滚动与手柄。单点卡片选中，再点一次或按 A 启动。Homebrew Menu 进入原版程序库。桌面程序快捷方式会向原版菜单发送选择和确认键，启动依据仍为客体的 `NextLoadPath`。退出程序返回程序库，使用“桌面”或 Android 返回键回到桌面。

EdiZon SE 3.8.37 来自整合包。用 L 进入配置，R 切换目录，X 切换选项，A 确认。重新进入 L 检查选项，按 + 浏览“关于”，B 返回主界面，再按 B 退出。原程序在离线时可能显示版本号 ??? 和更新提示，当前没有在线更新。配置页中的路径选择可能在重进时回到默认目录，已验证持久保存的项目是 X 选项。

程序库或桌面点“导入”会打开安卓文件选择器。本次实测直接选取整合包中解压的 `atmosphere/hbl.nsp` 可以回到原版菜单。选择根目录 `hbmenu.nsp` 则会看到 NCA 未支持提示，关闭后桌面快捷方式仍可打开 EdiZon，触屏 B 退出后焦点回到 EdiZon。默认启动已内置前者，无需手动导入。

部分 HNR 示例在原版菜单中有红色 ABI 兼容提示。EdiZon 主界面有个别图标显示为数字，按键操作可参考屏幕上下方的 HNR 控件。

## 实际支持范围

| 文件 | 本地行为 |
| --- | --- |
| `atmosphere/hbl.nsp` | 读取 PFS0 中的 main，校验并解压 NSO0 的三个 LZ4 段。在独立 ARM64 客体中执行 nx-hbloader 2.4.5。原加载器读取虚拟 SD 卡中的 hbmenu.nro，映射并跳到入口后，HNR 用新的执行上下文运行该菜单。 |
| `hbmenu.nro` | 运行上游 3.6.1。菜单截图是原版绘制的像素。桌面为安卓视图。四个 HNR 自制示例的虚拟目录副本附加图标和标题，已存档的身份不变。 |
| `switch/EdiZon/EdiZon.nro` | 使用原始中文程序。HNR 提供 libnx 线性帧缓冲、协作调度、Npad、虚拟用户和私有配置卷。主界面显示的是 HNR 为本程序的 seconfig.dat 建立的本地条目。没有接入真实主机账户、其他游戏存档、进程或系统模块。 |
| 根目录 `hbmenu.nsp` | 包含三个 NCA，与 hbl.nsp 不同。识别后明确提示不支持。 |
| 其他 NSP、XCI | 仅解析索引和判断支持范围。XCI 的 HEAD、HFS0、secure 目录仅用构造的测试数据验证。普通游戏包无法运行。 |

这条加载路径只接受本次验证的 NSO 构建。图形接口按 hbmenu 和 EdiZon 的特定构建适配。未实现完整的 Horizon、Atmosphère、Tegra GPU 或游戏 NCA 执行环境。DBI 和 Daybreak 在探针测试中均未进入可用界面。其余整合包 NRO 尚未验证。未在 OPPO Pad 3 Pro、Android 16 或实体手柄上验证。

## 本地构建与复测

先按 [原版菜单说明](../samples/hbmenu/README.md) 准备 Android 工具链、两种 ABI 的 Unicorn 和本地签名。把环境变量 `HNR_PACK` 指向原始整合包 ZIP，再运行 `pwsh -File android/Build.ps1 -Compatibility`。构建脚本仅读取两个指定文件并核对摘要。引导器与 EdiZon 随本地 APK 安装。未打包用户的完整压缩包、预置游戏、密钥或固件。

- `android/tests/NativeIntegration.java` 覆盖加载器交接、原版菜单输入、EdiZon 的界面变化和独立会话重启后设置像素比较。
- `android/tests/HbMenu-RoundTrip.ps1 -Adb <adb.exe> -ThirdParty -Evidence <目录>` 在专用 Android 模拟器上复测桌面、触屏、手柄和返回。省略 -ThirdParty 可测迷宫与存档手记。
- `android/tests/PackageCheck.java` 与 HorizonPackage.java 一起用 Java 11 编译，以 hbl.nsp 和根目录 hbmenu.nsp 为参数运行。包含截断、内容变动与构造的 XCI 索引负例。

本地测试包仅供原文件持有者使用。上游 [EdiZon SE](https://github.com/tomvita/EdiZon-SE) 标示 GPL-2.0，所给中文构建没有附带对应的修改源码。引导器的 [许可说明](https://github.com/switchbrew/nx-hbloader/blob/master/LICENSE.md) 与桌面字体子集的 OFL 文本已随 APK 保存。源码压缩包提供 HNR 自身代码及构建依赖，不包含中文 EdiZon 的对应源码。
