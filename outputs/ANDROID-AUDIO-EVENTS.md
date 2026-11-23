# HNR 0.11 · 音频播放完成事件

在 0.10 的 MapAlias 基础上，`audout:u` 增加 AutoSelect 列举、打开与音频流提交、读取释放标记。HNR 向客体报告零指针缓冲容量，接收普通 A/B 描述符，并验证与之配套的空 X/C 描述符和输出指针大小表。测试客体读取默认设备、注册完成事件，再提交 2,400 个 48 kHz 双声道 PCM 帧。

现代提交的释放标记和事件由 Android AudioTrack 已播放帧数推进。客体可以调用 SVC 0x18 等待音频事件，以 SVC 0x17 重置，重置后仍可取回释放标记。会话最多提交两秒 PCM，单次事件等待的预算为一秒，所有等待与休眠共用三秒预算。音频事件可等待，其他内核对象和客体线程仍待实现。旧版 MapAlias 提交保留 0.10 的复制确认语义。 [libnx CMIF 布局](https://github.com/switchbrew/libnx/blob/master/nx/include/switch/sf/cmif.h) · [Android AudioTrack 播放位置](https://developer.android.com/reference/android/media/AudioTrack#getPlaybackHeadPosition())

- ARM64 QEMU 在解释与原生模式通过合法及非法请求、未完成时等待、完成通知、重置、超时、取消和句柄关闭验证。
- Android 模拟器通过内置及导入路径。两个实例都在播放头报告至少 2,400 帧后收到完成事件。APK 界面入口显示 `HNR audout AutoSelect played` 和退出码 42。旧版 IPC、Vulkan 与媒体停止通过回归验证。
- 真机音频路由和输出、通用 libnx 初始化、标准 NVN 与 Adreno 驱动验证仍待进行。

重现 APK 使用 `android/Build.ps1`。执行 `android/tests/Build-Instrumentation.ps1` 和 `android/Smoke-Emulator.ps1 -Full` 可在同一次模拟器启动中验证运行时与界面。ARM64 使用 [0.10 的交叉编译方法](ANDROID-AUDOUT.md)，在七个样本参数后追加 `native-audout-auto.nro`。
