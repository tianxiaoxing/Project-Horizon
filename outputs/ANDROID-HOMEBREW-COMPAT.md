# HNR 0.14–0.15 · Homebrew 兼容

## 0.14 文件系统与显示基础

- `fsp-srv` 支持打开目录、逐批枚举、查询目录条目和文件大小、时间戳、卷容量、文件重命名、删除文件和删除空目录。目录枚举使用打开时的条目快照。打开中的对象会阻止删除或改名。路径规范、卷边界和原有配额仍适用。
- HNF2 增加创建、修改和访问时间。HNF1 保持可读，旧时间戳标记为未知。仅在后续明确提交变更时写入新格式。现有 NRO 内容摘要仍决定卷身份。
- Android 使用 `SurfaceView` 生命周期呈现已有 Vulkan 或软件渲染路径的像素。方向键、摇杆方向、常见手柄按钮可进入 HNR 的输入端口。暂停会清除输入并取消运行。Horizon HID 共享内存、VI 和 NVN 仍待实现。

## 0.15 标准 Homebrew 启动

兼容 APK 通过 Unicorn 2.1.4 执行 ARM64 客体，经同一 HNR 系统调用和 IPC 分发访问进程、文件系统、时钟与音频。它识别带 ASET 元数据的真实 NRO，将执行区、只读区、数据、TLS、栈和堆分开映射，并让原程序自己的启动代码执行重定位。支持虚拟内存查询、页权限和权限锁。主线程使用虚拟真实句柄。兼容模式由导入入口根据执行器选择。 [Unicorn 2.1.4](https://github.com/unicorn-engine/unicorn/tree/2.1.4)

未经改动的 [nx-hbmenu v3.6.1](https://github.com/switchbrew/nx-hbmenu/releases/tag/v3.6.1) 通过 libnx 基础初始化后进入应用，并走到图形初始化中对 `vi:u` 的请求。它随后通过客体 `svcBreak` 报告图形初始化错误。文件哈希为 `6cf6d130515723ebe0041c2479420caf9726895087439ff7b2e528c2ed39c100`。没有对该二进制做样本专用分支、补丁或固定成功返回。原测试 NRO 作为对照，确认同一执行引擎可以通过 Horizon IPC 写入文件、正常返回并再次执行。 [hbmenu 主程序](https://github.com/switchbrew/nx-hbmenu/blob/v3.6.1/nx_main/main.c) · [libnx 启动代码](https://github.com/switchbrew/libnx/blob/master/nx/source/runtime/init.c)

完整的上游图形程序退出、其他 Homebrew 兼容性、客体多线程以及 0.16 仍待实现。OPPO Pad 3 Pro 留到集中验收。

## 构建

- 在仓库根目录运行 `android/Build.ps1` 生成 0.14。此构建使用原 HNR 执行器。
- 兼容版使用 `android/tests/Build-CompatibilityProbe.ps1 -Abi x86_64 -FetchUpstream` 和 `android/tests/Build-CompatibilityProbe.ps1 -Abi arm64-v8a` 准备双 ABI 依赖，随后执行 `android/Build.ps1 -Compatibility`。匹配源包含固定版本的 Unicorn 完整源码和 GPLv2 许可。
- `android/tests/Build-Instrumentation.ps1 -CompatibilityApk` 与 `android/Smoke-Emulator.ps1 -Full -CompatibilityApk` 验证 APK 导入路径。可选 `-CompatibilityProbe` 另外运行独立验证程序。
- 文件系统协议验证使用 NDK r28c 的 `clang++ --target=aarch64-linux-android26 -std=c++17 -O2 -static -Iandroid/native android/native/hipc.cpp android/native/media.cpp android/native/storage.cpp android/tests/FilesystemSmoke.cpp -o work/android-build/filesystem-smoke` 并通过 QEMU 执行。


## 实测记录

- 双 ABI APK 均通过构建、签名和 16 KiB 对齐验证。ARM64 QEMU 通过目录读取、元数据、打开锁、重命名、删除和 HNF1/HNF2 数据回归。
- Android 模拟器安装了 0.15 APK。通过实际 NRO 导入入口两次运行原版 nx-hbmenu，都进入应用并在请求 vi:u 后报告相同错误。清理后可以重启到相同位置。
- 同一 APK 通过 NRO 启动、私有存档恢复、Vulkan 像素、音频和停止回归。界面启动图形样本后确认 Android 合成器创建了客体 SurfaceView 图层。
