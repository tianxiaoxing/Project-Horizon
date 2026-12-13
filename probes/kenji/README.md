# Windows Vulkan 实机渲染测试

这里是 HNR 图形资源代码的游戏集成测试。仅在本地构建，使用 Kenji-NX 的来宾系统、CPU、Maxwell 指令翻译和 Vulkan 驱动层。代码与测试结果均不随 APK 分发。

## 本地复现

在 Windows x64 的仓库根目录运行。使用已准备好的 Android NDK r28c、Git、Python 3.11 以上及 .NET SDK 9。默认 SDK 在 `work/034/dotnet`，也可指定 `DOTNET_ROOT`。在 `work/034` 放置以下两份 [Kenji-NX 2.0.5](https://git.ryujinx.app/projects/Kenji-NX/releases/tag/2.0.5) 的原始压缩包，构建脚本校验版本后离线提取。

- `ken-source.zip` 对应 [2.0.5 源码](https://git.ryujinx.app/projects/Kenji-NX/archive/2.0.5.zip)
- `kenjinx.zip` 对应 [Windows x64 发布包](https://git.ryujinx.app/projects/Kenji-NX/releases/download/2.0.5/kenjinx-2.0.5-win_x64.zip)

```powershell
python probes/kenji/build.py
python probes/kenji/run.py $BaseXci $LocalConfig $FirmwareZip
```

Windows 测试构建也从同一份源码编译 ARMeilleure。上游 2.0.5 按区域内偏移统一查找 JIT 代码，但释放时使用当前活跃区域的分配器。补丁把条目按区域分开保存与查找，并在重置时一同清空。该改动只在电脑测试主机生效。

每轮在 `work/034/session-*` 新建独立用户、固件和存档目录。仅使用指定本体，关闭持久化编译缓存与音频输出，使用英语、掌机模式和 Vulkan。程序隐藏窗口，在第 2520 帧开始模拟手柄操作，第 3060 帧结束。提前停止可在本轮目录中创建空文件 `stop-hnr`。这是针对本体 v1.0.0 新存档开场的输入时序，其他版本的剧情时长可能不同。检查 `frames` 中未加工的 1280×720 RGBX 帧和日志，单凭退出码不能判定动作成功。目录中可能有个人配置、游戏内容和运行数据，请勿分发。

若要从本项目生成的开场存档恢复，将环境变量 HNR_OPENING_SAVE 指向 work/034 下先前那轮完整测试的目录。测试仅把其中的 bis 复制到新目录，不修改原测试。第 720 帧起按间隔模拟 A 键确认继续和最近存档。请核对实际菜单画面，读取进度、剧情阶段和帧时序会影响输入到达的位置。

## 可选的 Android 联动检查

仅用于项目自有的 API 35 x86_64 虚拟机。默认不连接 ADB。先构建兼容版 APK 并启动测试设备，再执行以下命令。测试辅助程序只读取标准输入，按请求返回数据，不监听网络端口。

```powershell
$clang = 'work/native-toolchain/android-ndk-r28c/toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe'
$lib = 'work/android-compat-build/lib/x86_64'
& $clang --target=x86_64-linux-android26 -std=c++17 -O2 -static-libstdc++ android/tests/GuestResources.cpp "-L$lib" -lhnr_runtime -o work/034/guest-resources
$adb = (Get-Item work/android-tools/platform-tools/adb.exe).FullName
$d = '/data/local/tmp/hnr034'
& $adb -P 15039 -s emulator-5676 shell mkdir -p $d
& $adb -P 15039 -s emulator-5676 push "$lib/libhnr_runtime.so" "$lib/libunicorn.so" work/034/guest-resources "$d/"
& $adb -P 15039 -s emulator-5676 shell chmod 700 "$d/guest-resources"
$env:HNR_CHECK_ADB = $adb
try {
    python probes/kenji/run.py $BaseXci $LocalConfig $FirmwareZip
} finally {
    Remove-Item Env:HNR_CHECK_ADB
}
```

生成 SPIR-V 后交给 Android 库改写装饰指令。纹理以累计平面索引每 19 次抽一次，源和目标各不超过 64 KiB 时交给 Android 解排，其他平面由电脑上的同源库处理。两处返回结果都直接用于游戏，测试逐行对照旧转换器的有效字节。在联动模式中，针对来宾请求无限等待、测试主机原先限制为 1 秒的 GPU 同步点，改为最多等 30 秒。来宾显式指定的有限超时保持原值。ADB 通道仅用于测试设备，异常会使本次检查失败。着色器编译成硬件管线、绘制和帧回读始终在电脑上进行。
