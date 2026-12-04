# Project Horizon 3.2.0.24 源码构建

## 工具链

- 开发构建使用 JDK 17、Android SDK 34、Build Tools 35.0.0、CMake 3.22.1、NDK 27.3.13750724 和仓库自带的 Gradle 8.10.2 Wrapper。
- 运行时准备使用 Linux 或 WSL2、Docker、Git、GitHub CLI、Python 3.11+、Go、Rust、curl、tar、unzip、zstd 和 shasum。具体工具链和运行时来源分布在 `tools/` 的配置和构建脚本。
- 初始化子模块。MaliBridge 和 Syncthing Android 采用 `.gitmodules` 中的上游仓库及固定提交。

## 构建入口

配置 `JAVA_HOME` 和 `ANDROID_HOME`，配好 Docker 后，在仓库根目录执行：

```bash
git submodule update --init --recursive
DROIDDECK_GITHUB_REPOSITORY=Droid-Deck/DroidDeck \
DROIDDECK_CI_COMPONENTS=0 \
DROIDDECK_NDK_VERSION=27.3.13750724 \
  bash tools/build_local.sh
```

`tools/build_local.sh` 是 Linux 运行时组件的准备和构建入口。`tools/release/runtime_inputs.py` 检查生成文件及其源码指纹。准备好所需输入后，Android 层入口为：

```bash
./gradlew -PndkVersion=27.3.13750724 :app:assembleDebug
```

默认开发构建使用本机 Android debug 签名。`-PhorizonSigningKeystore=/当地路径/你的开发密钥` 可以指定自己的签名材料。原测试 APK 的签名材料由维护者保管。

## 另外准备的输入

| 项目 | 取得方式和用途 |
| --- | --- |
| Linux 和原生预编译输入 | `tools/build_local.sh` 的构建、下载与校验流程。`app/src/main/jniLibs/arm64-v8a/` 及 `app/src/main/cpp/waylandcomp/prebuilt/lib/` 中的上游原生库，可以从固定的 [DroidDeck `4349563`](https://github.com/Droid-Deck/DroidDeck/tree/4349563fd10a3035810552c846f9348c3fc604ea) 对应目录取得。运行时清单生成到 `app/build/`。 |
| Ubuntu 的 Steam 拼音 | 从 Horizon 源码构建 Ubuntu 时，`tools/ubuntu/setup.sh` 会核验 IBus 和精确的 `pinyin` 引擎。使用已部署的 [DroidDeck Ubuntu rc7](https://github.com/Droid-Deck/DroidDeck-Components/releases/tag/ubuntu-r1-rc7) 时，可用 Ubuntu 包管理器补装 `ibus-pinyin`。 |
| nx2Arm 工具链 | 从 [官方 v0.4.1-alpha06 发布页](https://github.com/zFitness/nx2androidX/releases/tag/v0.4.1-alpha06) 下载 `nx2arm-v0.4.1-alpha06.apk`。`python3 tools/release/stage_nx2arm.py /路径/nx2arm-v0.4.1-alpha06.apk /临时输出/sx` 会核验官方 APK 和兼容配置的 SHA-256。将三个 `.pkg`、`build-id` 和 `profiles.json` 放入 `app/src/debug/assets/horizon/sx-builds/`，将 `libadrenotools.so` 放入 `app/src/debug/jniLibs/arm64-v8a/`，并将 `font/` 放入 `app/src/debug/assets/`。暂停菜单使用官方 `font/ui.bin`，由脚本从 APK 提取，仓库保留相应字体许可证。源码所对应的兼容配置提交仍为 `bf1e4edd48b448bbe3f8fadab6a14ff1819ac742`。 |
| Switch 原生宿主及诊断样例 | 当前实机测试版使用经本地生成的 ARM64 宿主库，以及历史 Counter/Homebrew 诊断输入。这个源码快照保留接口及移植入口，暂未包含能够从空目录重建全部历史诊断二进制的完整流程。 |
| Watt Toolkit | `tools/watt/prepare_payload.py` 使用固定哈希的 Watt Toolkit 3.3.0 Linux ARM64 归档、兼容库及相应 ARM64 Ubuntu Xvfb／NSS `certutil` 预备资产。兼容库的源码和 PowerShell 构建命令在 `tools/linuxfs/watt/`。准备归档到 `app/build/prepared-assets/watt/watt-toolkit-3.3.0-aarch64.tar.zst` 后，可用 `-PrequireWattPayload=true` 在构建时明确检查瓦特文件。 |
| Win64 测试示例 | 可选。MIT 源码和构建脚本位于 `tools/horizon-win64-sample/`。 |

这个源码快照尚未在空白构建主机上重建完整的 3.2.0.24 真机 APK。测试版使用了预备组件和本地生成的输入。APK、运行时大包、游戏文件、授权文件、私有缓存和设备数据均独立于这个源码快照。上游 CI 发布工作流也没有在此仓库启用。
