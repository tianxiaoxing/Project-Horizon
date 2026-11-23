# HNR 0.7 · NRO 导入、重定位与客体堆

0.7 将带 MOD0 的 NRO 接入原有的「导入 NRO」与程序库。导入前检查 NRO 布局、现有指令子集和重定位表。支持的文件按 SHA-256 存入 HNR 私有库，重新打开时验证同一份内容。用户导入的 MOD0 文件选择有执行预算的 C++ 解释器。直接运行 APK 内置样本时，ARM64 设备仍使用原生算术路径。原有的自定义格式、样本存档和位图功能保留。

运行时识别只读区内的 MOD0，并处理 ELF 的 AArch64 相对 RELA 和压缩 RELR。所有修补先检查，再写入客体的可写副本。拒绝写入代码或只读段、无基址的 RELR 位图、重复修补及解析不到的动态依赖。客体堆最大 16 MiB，按 2 MiB 粒度扩缩并清零新分配空间。SVC 0x29 现可查询部分进程内存参数，SVC 0x01 可调整客体堆。

其中一个原创 NRO 使用 RELA 和 RELR（含位图）指向同一段文本，验证 BSS 初始清零，查询堆基址、分配和写入，再清空并重新分配。成功时输出 NRO loader and heap ready 并返回 42。

重定位与内存调用对照 [libnx 动态装载实现](https://github.com/switchbrew/libnx/blob/master/nx/source/runtime/dynamic.c) 和 [堆初始化](https://github.com/switchbrew/libnx/blob/master/nx/source/runtime/init.c)。HNR 仍只覆盖现有指令和 ABI 的子集。常规 libnx 启动、外部符号导入、Vulkan/NVN 和音频尚未完成。

## 集中验证

- Windows 构建双 ABI APK，通过签名和 16 KiB 对齐检查。
- ARM64 QEMU 运行同一核心。四个样本覆盖了原生和解释路径，新样本验证重定位、BSS、堆复用及错误重定位拒绝。
- Android x86_64 模拟器安装签名 APK，经后台 Instrumentation 运行四个内置样本，并通过与导入相同的目录对象验证 NRO 的校验、保存字节、重新打开和解释执行。
- 0.7 未安装到平板。本轮无需人工验收。

构建使用 `pwsh -NoProfile -File android/Build.ps1`。模拟器先运行 `android/tests/Build-Instrumentation.ps1`，再运行 `android/Smoke-Emulator.ps1 -RuntimeOnly`。ARM64 验证沿用 0.6 的 NDK 编译方法，增加 `android/native/relocate.cpp`，运行时在原三个 NRO 参数后加 native-loader.nro。
