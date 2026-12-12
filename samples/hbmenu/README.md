# HNR 0.18 · 原版 hbmenu

兼容版 APK 直接运行 [Switchbrew nx-hbmenu 3.6.1](https://github.com/switchbrew/nx-hbmenu/releases/tag/v3.6.1) 发布包里的 `hbmenu.nro`。文件大小为 2,455,539 字节，SHA-256 为 `6cf6d130515723ebe0041c2479420caf9726895087439ff7b2e528c2ed39c100`。构建和运行均核对文件摘要。旧版 0.17 的菜单移植源码仅保留作历史参考，构建脚本不再编译它。

## 运行路径

1. 准备好 README 列出的 Android 工具链后，在根目录依次执行 `pwsh -File android/tests/Build-CompatibilityProbe.ps1 -Abi arm64-v8a -FetchUpstream` 和 `pwsh -File android/tests/Build-CompatibilityProbe.ps1 -Abi x86_64` 准备 Unicorn 与原版程序。执行 `pwsh -File android/Build.ps1 -Compatibility` 构建 APK。签名密钥不随源码分发，独立开发环境可先运行默认构建生成自己的本地签名，仅同签名支持覆盖安装。菜单资源随 APK 安装，无需另装固件或导入菜单。通过文档选择器导入相同的原文件也能直接启动。
2. HNR 在 Unicorn 中执行原版 ARM64 入口，提供 applet、HID、字体、虚拟 SD 卡和启动参数。libnx 初始化和激活 Npad 后，Android 方向键和确认键通过共享内存送入原程序。触屏选择卡片会转换为方向键，点击已选卡片会发送 A。
3. 原版程序扫描 `sdmc:/switch`，读取条目、切换选择并绘制 1280 × 720 RGBA 图像。HNR 为这个特定构建的图形函数提供线性帧缓冲，为工作线程提供协作调度。Android 展示整帧。字体来自 Android 和本目录的手柄符号字体，后者由 `keys.py` 生成。
4. 只有客体正常退出、写回的 `NextLoadPath` 指向本次挂载的程序时，HNR 才分派启动。被选程序退出后重启原版 hbmenu，通过 Npad 方向键恢复选择位置。

## 验证与边界

`android/tests/NativeIntegration.java` 验证菜单帧、按键、目标路径和会话清理。`android/tests/HbMenu-RoundTrip.ps1` 在 Android 模拟器上检查通关、B 退出、系统返回、存档与焦点恢复。

图形、线程与离线 NetLoader 处理使用 3.6.1 发布版的函数地址。当前支持本地浏览和启动，闲置时暂停刷新。未实现完整 Tegra 图形栈、网络加载和所有菜单快捷键。原版界面保留 Applet Mode 和部分示例的 ABI 警告。示例缺少标准图标时会显示默认图标。已测示例可运行，其他 NRO 依赖的系统服务仍须逐项验证。
