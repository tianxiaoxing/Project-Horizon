# HNR 0.13 · 私有文件与存档

原创 `native-storage.nro` 使用 SVC 0x21 和 Horizon `fsp-srv` 域 IPC。它打开虚拟 SD 卷，建立 `/save`，创建文件，写入并读回八个字节，通过 `IFileSystem::Commit` 提交。下一次会话重新载入数据，读到同一内容后返回 42。样本通过克隆域会话访问文件，验证指针路径和 MapAlias 数据缓冲区。 [libnx 文件系统接口](https://github.com/switchbrew/libnx/blob/master/nx/source/services/fs.c)

| 接口 | 支持的请求 |
| --- | --- |
| CMIF 控制 | 转为域、克隆会话、查询路径指针容量、关闭 |
| `IFileSystemProxy` | SetCurrentProcess、OpenSdCardFileSystem |
| `IFileSystem` | CreateFile、CreateDirectory、GetEntryType、OpenFile、Commit |
| `IFile` | Read、Write、Flush、SetSize、GetSize |

每个卷以 NRO 内容 SHA-256 命名，在 Android 应用私有 `files/native-volumes` 中存储为快照。同内容的内置和导入样本可以恢复同一份数据。不同内容使用独立卷。同一应用进程串行执行持久化会话。客体路径只用于虚拟目录键。路径输入接受规范的绝对 ASCII 路径，每卷最多 32 个节点、256 KiB 文件数据，单文件最多 64 KiB。卷打开时校验结构和上限。提交、显式 Flush 或 Write 的 Flush 选项触发 AtomicFile 写入与读回校验；未提交的改动随会话结束丢弃。 [Android AtomicFile](https://developer.android.com/reference/android/util/AtomicFile)

虚拟 SD 卷属于当前程序。目录枚举、重命名、删除、Switch 系统存档接口、通用 libnx 启动和标准 NVN 仍待实现。按内容摘要隔离也意味着更新 NRO 字节会得到一个新卷。本轮的 APK、源码、数据和测试均位于独立 HNR 环境。

## 重现

- `android/Build.ps1` 构建双 ABI 签名 APK。调用 `android/tests/Build-Instrumentation.ps1` 和 `android/Smoke-Emulator.ps1 -Full` 可以验证导入、存档与界面。
- ARM64 使用 NDK r28c 的 `clang++ --target=aarch64-linux-android26 -std=c++17 -O2 -static -Iandroid/native android/native/runtime.cpp android/native/hipc.cpp android/native/relocate.cpp android/native/graphics.cpp android/native/media.cpp android/native/storage.cpp android/tests/NativeSmoke.cpp -o work/android-build/private-storage-smoke`。使用 QEMU 运行，并依序传入 `native-exit`、`native-ipc`、`native-tls`、`native-loader`、`native-graphics`、`native-media`、`native-audout`、`native-audout-auto`、`native-boot`、`native-storage` 的 NRO。

## 验证结果

- ARM64 QEMU 在原生算术和解释路径中均完成提交和重新打开。样本拒绝了穿越根目录的路径和超限大小。测试还验证了提交失败与截断卷都能返回错误。
- Android 模拟器用内置样本提交，通过导入的同一 NRO 恢复。修改一个字节后得到独立卷，截断的测试卷被拒绝且原文件保留。APK 界面两次运行分别输出 `HNR save committed` 和 `HNR save restored`。
- 同轮 Android 回归通过现有 Homebrew 启动、Vulkan、音频完成事件与停止流程。OPPO Pad 3 Pro 验收留到集中真机验证。
- 双 ABI APK 的签名和 16 KiB 对齐通过验证。离线 Gradle Debug 构建通过。日志见 `android-private-storage-*.txt`。
