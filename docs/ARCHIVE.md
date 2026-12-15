# HNR · 构建输入与归档说明

[项目首页](../README.md) · [更新记录](../CHANGELOG.md) · [校验值](SHA256SUMS.txt)

## 如何选择

**当前测试版** · [0.40-test](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/hnr-v0.40-test)，Android versionCode 42，包名 org.hnr.experimental。HNR 的版本号和主线 Project Horizon 相互独立。

**历史归档** · [0.1 至 0.39-test](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/hnr-archive-0.1-0.39)，共 41 份旧版安装包，供研究和复现。请先备份存档。Android 通常会阻止降级，卸载可能清除应用私有数据。早期版本只提供原型功能。

- 每版标签采用 hnr-v 加完整版本名，详见更新记录。公开提交保留研发顺序，过滤本机构建日志、个人路径和运行数据，因此提交哈希与内部记录不同。
- 0.1 使用对应的历史源码重新构建。0.15 从迁移归档取回。0.14 基础版与 0.15 兼容版共用一份源码，构建参数不同。其余安装包以当时留存的 APK 为基础。
- 0.38 和 0.39 没有独立原始提交。还原后用当时工具链重建安卓代码，补入构建目录保留的 NetDrive$1 和 RetailActivity$Stick 两个内部类，得到与存档逐字节一致的 classes.dex。原生库和托管程序未做同级别的二进制重建验证。
- 0.40 使用实机测试对应的工作区源码。公开安装包保留程序逻辑，移除测试专用内容和原生调试字符串中的本机路径。已检查版本号、签名、文件对齐、安卓代码和运行库内容，未在每个公开包上重新执行全部真机测试。
- 旧文档中提到的「内部测试」和文件名是研发时的状态。旧版内置的特定汉化 NRO、第三方游戏样例、从固件提取的图标、动画和音效均未公开。保留开源自制程序和加载器。带 UI 声音的公开版使用 HNR 生成的提示音。

## 构建与依赖

历史标签保存各阶段源码与脚本，完整构建仍需准备依赖。当前构建使用 PowerShell 7、JDK 17、Android SDK 36、Android NDK r28c、Kotlin、Python 和 .NET SDK。具体版本、摘要及目录见 [工具链清单](../android/toolchain.lock.json)、[原生清单](../android/native/toolchain.lock.json)、[手机运行库脚本](../android/phone/build.py) 和 [0.35 构建说明](HNR-0.35-test.md)。

- [Unicorn 2.1.4](https://github.com/unicorn-engine/unicorn/tree/2.1.4) 用于自制程序执行，包含 QEMU 衍生代码。参见 APK 的 unicorn-COPYING.txt 与 [早期兼容说明](../outputs/ANDROID-HOMEBREW-COMPAT.md)。
- [libnx 4.12.0](https://github.com/switchbrew/libnx/tree/v4.12.0)、[nx-hbmenu 3.6.1](https://github.com/switchbrew/nx-hbmenu/tree/fd26270a4e4b6994886a57b0738d98229ab4094e)、[nx-hbloader](https://github.com/switchbrew/nx-hbloader) 的声明随对应构建提供。
- 部分构建包含未修改的 suyu libretro 核心。[上游发行版](https://github.com/suyu-emu/suyu-main/releases/tag/v0.1.4) · [对应源码](https://github.com/suyu-emu/suyu-main/releases/download/v0.1.4/suyu-v14.1.0-source.tar.gz) · [依赖源码](https://github.com/suyu-emu/suyu-main/releases/download/v0.1.4/suyu-v14.1.0-dependency-sources.tar) · [构建与校验](../android/Build-Retail.ps1)。
- [Kenji-NX 2.0.5 依赖及源码入口](../probes/kenji/README.md) · [HNR 的安卓适配与补丁](../android/phone) · [SPIRV-Tools](https://github.com/KhronosGroup/SPIRV-Tools)。其他上游声明见 APK 的 assets 和 [兼容组件说明](../android/COMPAT-NOTICE.txt)。

保留的历史打包脚本面向本地测试环境，部分需要未随源码提供的本地输入。公开归档不包含签名私钥，无法直接用同一签名构建。未经核对请勿分发本地测试输出。
