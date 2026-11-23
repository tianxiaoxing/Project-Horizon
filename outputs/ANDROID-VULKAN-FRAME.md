# HNR 0.8 · 客体图形帧与方向输入

新增的原创 NRO 按输入选择绘制位置，提交背景颜色及三个矩形。原生运行时校验命令边界，交给 Android Vulkan 离屏渲染，再读回 ARGB 像素给 Android Bitmap。应用的「运行图形样本」显示画面，预览期间按左、右方向键会重新运行样本并显示更新的帧。无法初始化 Vulkan 时回退到软件矩形渲染，界面会标明实际后端。

这是单帧图形接口。SVC 0x7F02 接收一帧 HNR 格式绘制描述，最多 16 个不透明矩形，尺寸上限 192×108，实测样本为 96×54。SVC 0x7F03 返回宿主提供的方向快照。渲染后端接收与 Android UI 无关的 GraphicsFrame，界面只接收尺寸、后端和 ARGB 像素。未来可替换输入提供方和帧接收方，保留同一套程序会话和能力查询边界。当前不改动 Project Horizon。待功能范围和设备兼容性明确后再准备正式对接。

Vulkan 实现使用离屏颜色附件、矩形清除、图像到缓冲区复制及主机读回同步。参考 [Khronos 矩形清除规范](https://docs.vulkan.org/refpages/latest/refpages/source/vkCmdClearAttachments.html) 和 [Android NDK Vulkan 指南](https://developer.android.com/ndk/guides/graphics/getting-started)。客体协议是 HNR 自有接口，NVN、着色器翻译、持续渲染、音频和实际手柄兼容性仍待实现。

## 集中验证

- 双架构签名 APK 通过签名与 16 KiB 对齐检查。
- ARM64 QEMU 验证了客体输入、绘制命令的位置变化，以及越界矩形被拒绝。像素用 C++ 参考渲染检查。
- WSL 的 Mesa Lavapipe 实际执行同一份 Vulkan 渲染器。两种输入状态的读回像素与参考渲染逐像素一致。归档的 PNG 取自 Vulkan 的右方向状态。
- Android 模拟器因 Windows 可用提交内存不足，未能启动。Android JNI 到 Bitmap 和方向键分发的本版运行检查仍待条件允许时验证。
- 0.8 未更新 OPPO Pad 3 Pro，Adreno 750 尚无本版测试结果。

构建使用 `pwsh -NoProfile -File android/Build.ps1`。后台验证先运行 `android/tests/Build-Instrumentation.ps1`，再运行 `android/Smoke-Emulator.ps1 -RuntimeOnly`。ARM64 QEMU 验证沿用装载器测试，编译时加 graphics.cpp，运行时把 native-graphics.nro 作为第五个样本参数。
