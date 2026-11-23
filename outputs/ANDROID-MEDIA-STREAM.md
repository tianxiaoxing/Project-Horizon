# HNR 0.9 · 单会话音视频流

原创音视频 NRO 在同一次运行里交错提交 8 帧图形和 8 段 16 kHz、16 位单声道 PCM。运行中捕获方向输入，后续帧会改变位置，无需重新启动 NRO。应用会在收到回调时显示画面，并用每个会话专属的 Android AudioTrack 播放音频。停止按钮和 Activity 进入后台都可取消该样本，音频设备在会话结束时释放。

宿主端口提供输入快照、逐帧输出、PCM、节拍和取消查询。旧样本的单帧和导入解释路径继续使用原有结果语义。新增 HNR PCM 包从 SVC 0x7F04 提交，规格为 HNAU、小端采样数和 PCM 数据。节拍使用现有 Horizon SVC 0x0B 的非负短时等待子集。当前每会话最多 16 帧、2 秒 PCM 和 3 秒客体等待。流式 Vulkan 使用前版的逐帧离屏渲染与读回，每帧仍重新建立渲染资源，未做交换链或按显示刷新率优化。

Android 端使用非阻塞 PCM 写入和取消感知的退避。参考 [Android AudioTrack](https://developer.android.com/reference/android/media/AudioTrack) 及 [libnx 休眠调用](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/kernel/svc.h)。客体图形与 PCM 仍是 HNR 自有协议，标准 NVN、Switch 音频服务、通用 libnx 启动和实机手柄兼容性未完成。与 Project Horizon 的交接保持在宿主接口提案范围内。

## 集中验证

- 双 ABI 签名 APK 通过构建、签名和 16 KiB 对齐。原有导入和旧样本回归通过。
- ARM64 QEMU 在两个执行模式下验证八帧、25,600 个 PCM 采样、运行期换方向与停止。导出的 WAV 来自这次客体 PCM 回调。
- Mesa Lavapipe 实际执行了同一 Vulkan 后端。八个音视频会话帧逐像素与参考值相同。
- Android x86_64 模拟器安装签名 APK。后台验证确认 Vulkan Bitmap、实时媒体回调和提前停止均有效。AudioTrack 单独成功接收了静音测试数据。蓝牙、扬声器和 Adreno 750 仍待集中真机验证，本次没有更新平板。

Windows 构建使用 `pwsh -NoProfile -File android/Build.ps1`。Android 后台验证使用 `android/tests/Build-Instrumentation.ps1` 与 `android/Smoke-Emulator.ps1 -RuntimeOnly`。ARM64 测试沿用 0.8 的编译路径，增加 media.cpp，第六个 NRO 参数为 native-media.nro，任选第七个路径导出原始 PCM。
