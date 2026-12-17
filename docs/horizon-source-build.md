# Project Horizon Android 源码构建

## 3.2.0.31 正式版

检出 [v3.2.0.31](https://github.com/tianxiaoxing/Project-Horizon/tree/v3.2.0.31) 可获取正式版源码。它与 [3.2.0.31 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.31-preview) 指向同一提交，使用 `versionCode 31`，沿用 3.2.0.26 的应用包名、ARM64 架构和 Android 8.0 最低要求。正式版复用预览版 APK，尚未验证从源码逐字节复现。

下方第 1 至 10 节记录 [3.2.0.26](https://github.com/tianxiaoxing/Project-Horizon/tree/v3.2.0.26) 的构建基线。构建 3.2.0.31 时，请先按以下说明准备新版输入。

- 从 [nx2Arm v0.5.0-alpha01](https://github.com/zFitness/nx2arm/releases/tag/v0.5.0-alpha01) 准备上游 APK 和可选的滚动配置 ZIP。运行 `python3 tools/release/stage_nx2arm.py <APK> <新目录> --profiles <配置ZIP>`。校验值在脚本内。使用输出的基础工具、环境包和配置替换第 4 节中旧版同名输入。将配置 ZIP 放入 `app/src/debug/assets/horizon/sx-builds/`。
- 从 [DroidDeck 0.8.0085](https://github.com/Droid-Deck/DroidDeck/releases/tag/0.8.0085) 准备官方 APK，在仓库根目录运行 `python3 tools/release/stage_horizon_ime.py <APK>`，脚本先核对 SHA-256，再提取本版需要的 Steam 运行文件。
- nx2Arm 脚本额外生成 `edge.zip`，同样放到 `sx-builds/`。DroidDeck 脚本额外部署 Fossilize 工具和许可。
- 合成器与 NPU 代码需要重新编译。ZeroFG 使用仓库内固定到 1e4b887c 的源码包。DroidDeck 脚本还会提取会话快照工具、预加载库和 DSP 模块，准备好后再生成运行时输入清单。LSFG 所需的商业软件由使用者自行安装。
- 3.2.0.31 沿用 PulseAudio 13.0，修复了音频库的 16 KB 内存页对齐问题。请重新构建音频库和模块，避免复用旧产物。`tools/build_local.sh` 会检查 APK 中的音频文件，并运行 `zipalign -c -P 16 4` 和 `apksigner verify`。

## 3.2.0.26 正式版构建基线

本文对应 2026 年 12 月 8 日发布的 [3.2.0.26 预览版](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.26-preview)，源码基准为 [`f139198`](https://github.com/tianxiaoxing/Project-Horizon/commit/f139198f65d64838de9bf6dfc6572bf36eb9e78a)。3.2.0.26 正式版沿用同一份 APK 和源码。以下构建说明依据该提交的源码、脚本及既有交接记录整理，不代表已经在空白主机重建并验证了完整预览 APK。

## 1. 先选择构建目标

| 目标 | 方式 | 边界 |
| --- | --- | --- |
| Horizon 完整开发 APK | 准备 Linux、Android 原生及内置 Switch 输入，执行 `tools/build_local.sh` 或在输入齐备后执行 `:app:assembleDebug` | 当前公开的本地完整构建入口仅支持 debug；需要额外的预编译文件和历史宿主输入。 |
| 仅使用花生（Peanuts Native） | 安装 Horizon 后选装官方独立 APK | 不需要将花生源码、APK 或原生库加入 Horizon 的 Gradle 工程；仅停用内置 nx2Arm 不等于改变 APK 的打包内容。 |
| 使用内置 nx2Arm | 随 debug APK 打包 alpha06 工具链及对应宿主；运行时导入兼容配置 | 独立 alpha07 的发布不自动升级 Horizon 内置环境。 |
| 更新独立 nx2Arm | 从上游发布页安装官方 Android APK | 独立应用的工具链、宿主及数据独立管理；Linux AppImage 与 Profile ZIP 不是 Android 安装包。 |
| 试用上游代码功能 | 匹配已安装 APK 的 Horizon 源码，使用 Dev Harness / Lab 覆盖层 | 只适用于可覆盖的应用代码和资源；不替代完整 APK，不升级原生宿主或运行时大包。 |

Horizon 的应用包名为 `org.projecthorizon.integrated.p3.integration.frontend`，`versionName` 为 `3.2.0.26`，`versionCode` 为 `26`。目标设备为 ARM64（`arm64-v8a`）、Android 8.0（API 26）及以上。花生和 Lab 有各自更高的条件，详见下文。

## 2. 工具链与源码准备

### 主机构建工具

- JDK 17；Android SDK Platform 34、Platform Tools（含 adb）、Build Tools 35.0.0、CMake 3.22.1。`app/build.gradle` 的 `compileSdk`、`targetSdk` 均为 34。Build Tools 35.0.0 是既有开发及 Lab 配置，本地脚本最后选择已安装的最高版本 Build Tools，并检查 `zipalign`、`apksigner`。
- 仓库 Gradle Wrapper 8.10.2、Android Gradle Plugin 8.8.0、Kotlin / Compose Compiler Plugin 2.1.0。Maven 依赖从 Google Maven、Maven Central、JitPack 等配置的仓库取得。
- **NDK 版本须显式核对。** 本提交 `tools/ci/toolchains.env` 固定 `30.0.16248370`，也是未指定 `-PndkVersion` 时 `app/build.gradle` 读取的默认值。历史 Horizon 开发与 Windows 交接使用 `27.3.13750724`（r27d）；它仍可通过参数显式选择，但不能据此认为两套 NDK 的运行时缓存或生成二进制可互换，也未验证本预览版从空白主机使用默认 NDK 的全量构建。
- 完整运行时准备建议使用 Linux / WSL2：Docker（可运行交叉编译容器）、Git、GitHub CLI（`gh`）、Python 3.11+、Go、Rust stable、`cargo-ndk`、curl、tar、unzip、zstd、shasum；Linux 主机还需要相应 MinGW 交叉编译器（`x86_64-w64-mingw32-gcc`、`i686-w64-mingw32-gcc`）。网络须能访问脚本锁定的下载源和依赖仓库。原生 Windows 构建的已知记录基于预备输入，不等同于从零运行 Linux 构建脚本。
- Docker 镜像默认由 `tools/docker_platform.sh` 选择，`tools/docker_preflight.py` 检查 Docker 并在缺少镜像时依据 `tools/local-cross.Dockerfile` 构建。按需设置 `DROIDDECK_DOCKER_PLATFORM`，不要混用不同目标架构的缓存。

### 固定源码基准

```bash
git clone --recurse-submodules https://github.com/tianxiaoxing/Project-Horizon.git
cd Project-Horizon
git switch --detach f139198f65d64838de9bf6dfc6572bf36eb9e78a
git submodule update --init --recursive
git submodule status --recursive
```

MaliBridge (`external/MaliBridge`) 与 Syncthing Android (`tools/syncthing/syncthing-android`) 按 `.gitmodules` 和 Git 固定的子模块提交初始化；当前分别为 `64a3f223547918315cad8773b20693459fd3a945` 和 `f8819078e7dec1e8a954eec839febd9f7385294e`。不要把子模块直接更新到上游最新 HEAD。需要修改代码时另建本地分支。

配置 `JAVA_HOME`、`ANDROID_HOME`（也可使用 `ANDROID_SDK_ROOT`）指向已安装的实际路径。按 SDK Manager 可用情况安装所需版本；若固定 NDK 暂不可取得，应记录阻塞或显式使用经核对的历史 NDK，而不是静默更换版本后声称与原发布包一致。

## 3. 完整 APK 的外部构建输入

源码仓库包含应用、脚本和许可证，但不是完整的二进制依赖包。先准备以下输入，再构建 APK；`tools/build_local.sh` 不负责生成所有 Horizon 专用资产。

| 输入 | 来源与用途 |
| --- | --- |
| Linux / PC 运行时、原生预编译库 | `tools/build_local.sh`、`tools/components/recipes.json`、`tools/packs/` 及相应 `release.env` 管理编译、固定下载与校验。涉及 Linux preload、Proot、Gamescope、音频、GPU 驱动、商店组件、桌面等；生成 `app/src/main/assets/linuxfs/`、`app/build/prepared-assets/`、`app/build/packs/` 等输入。 |
| Android 原生库及 Wayland | `app/src/main/jniLibs/arm64-v8a/` 和 `app/src/main/cpp/waylandcomp/prebuilt/lib/` 中的部分库不在公开源码树中。特别是 CMake 直接链接 `prebuilt/lib/libwayland-server.so`。历史指南给出的来源是固定的 [DroidDeck `4349563`](https://github.com/Droid-Deck/DroidDeck/tree/4349563fd10a3035810552c846f9348c3fc604ea) 对应目录；须核对实际文件、ABI、哈希及适用版本，必要时使用维护者提供的可核验构建输入。不要把未知版本的 `.so` 当作可互换的补丁。 |
| Rust 商店引擎 / MaliBridge | Gradle `buildRustStores` 通过 `rustup run stable cargo ndk` 构建 ARM64 Android 商店引擎；`buildVkBridgeServer` 使用固定 MaliBridge 子模块。历史 Windows 交接复用了部分已核验产物；从零构建仍需相应工具链。 |
| 内置 nx2Arm alpha06 | 第 4 节准备三个 `.pkg`、构建标识、Profile 元数据、`libadrenotools.so` 和字体。 |
| Switch 原生宿主及诊断样例 | 当前实机测试版另用了本地生成的 ARM64 宿主库（例如诊断代码加载的 `libdmhost.so`）及历史 Counter / Homebrew 诊断输入。公开快照保留接口和移植入口，但没有能够从空目录重建全部历史二进制的完整流程。取得匹配的可核验输入或明确记录缺失；不得将工具链提取成功等同于宿主完整。 |
| Ubuntu / Steam 拼音 | 从源码构建 Ubuntu 时，`tools/ubuntu/setup.sh` 校验 IBus 和精确的 `pinyin` 引擎。使用历史 [DroidDeck Ubuntu rc7](https://github.com/Droid-Deck/DroidDeck-Components/releases/tag/ubuntu-r1-rc7) 预备环境时，可通过 Ubuntu 包管理器补装 `ibus-pinyin`。这属于 PC 运行环境准备，不是 APK 内置花生的依赖。 |
| Watt Toolkit（可选） | [Watt Toolkit 3.3.0](https://github.com/BeyondDimension/SteamTools/releases/tag/3.3.0) Linux ARM64 归档及额外兼容输入，见第 8 节。 |
| VITURE / UVC（可选） | 若需相应硬件支持，提供合法取得的完整厂商 SDK 或 UVC 构建目录；Gradle 参数 `-PvitureSdkDir=...`、`-PuvcDir=...`（或 `local.properties` 的 `droiddeck.vitureSdk`、`droiddeck.uvcDir`）。指定路径后脚本检查必需库、头文件、许可证；未指定时不构建这些可选桥接。详见 `docs/development/viture-sdk.md` 与 `docs/third-party/uvc/README.md`。 |
| Win64 测试示例（可选） | MIT 源码和脚本在 `tools/horizon-win64-sample/`，输出 `app/src/main/assets/horizon/pc/HorizonWin64Sample.exe`。该脚本使用 `ANDROID_NDK_HOME` 下的 Linux x86-64 LLVM 工具，历史参数为 NDK r27d；它不是构建 Horizon 前端的必要条件。 |

保留所有上游许可证和通知；游戏、授权文件、固件、个人存档、私有缓存、发布签名材料不由此源码快照提供。

## 4. 内置 nx2Arm：alpha06 的固定工具链

`app/src/debug/java/com/nx/android/data/Env.kt` 和 `tools/release/stage_nx2arm.py` 均固定 `v0.4.1-alpha06`。该环境在 Horizon 的 PRoot 中运行，内置移植入口及资产位于 `app/src/debug/`，所以完整内置功能以 debug APK 为目标。

从 [官方 alpha06 发布页](https://github.com/zFitness/nx2androidX/releases/tag/v0.4.1-alpha06) 下载 `nx2arm-v0.4.1-alpha06.apk`，不要用 alpha07 APK 替代。脚本校验 APK SHA-256、`nx2a.phone-assets.v2` 清单格式、配套 Profile 元数据的 SHA-256 及必需工具，随后拆分工具包并提取字体与 `libadrenotools.so`。

固定值（取自 `stage_nx2arm.py` 和随源码提供的 `profiles.json`）：

| 项目 | 固定值 |
| --- | --- |
| alpha06 APK SHA-256 | `182dc6b315e6798e892fc3b0ece6f8789367bf38d07b2bf5cc5b1efa20153602` |
| Profile ZIP SHA-256（当前打包元数据对应版本） | `5e9cf1ba07fa020b0706d6aec1002c8b9fd3be4ae42607e65d7789a79c289480` |
| Profile 源码提交 | `bf1e4edd48b448bbe3f8fadab6a14ff1819ac742` |

在仓库根目录执行下列示例（先把 `NX2ARM_APK` 改成真实路径；输出目录 `sx` 必须尚不存在）：

```bash
NX2ARM_APK=/path/to/nx2arm-v0.4.1-alpha06.apk
STAGE_DIR=$(mktemp -d)
SX="$STAGE_DIR/sx"
python3 tools/release/stage_nx2arm.py "$NX2ARM_APK" "$SX"

mkdir -p app/src/debug/assets/horizon/sx-builds \
  app/src/debug/jniLibs/arm64-v8a app/src/debug/assets/font
cp "$SX"/rootfs.pkg "$SX"/dotnet.pkg "$SX"/tools.pkg \
  "$SX"/build-id "$SX"/profiles.json app/src/debug/assets/horizon/sx-builds/
cp "$SX/libadrenotools.so" app/src/debug/jniLibs/arm64-v8a/
cp -R "$SX/font/." app/src/debug/assets/font/
```

- `rootfs.pkg`、`tools.pkg`、`dotnet.pkg` 必须与 `build-id` 配套使用。运行时按标识解包并检查 Python、porter、Clang 和 .NET；它们不是可随意混用的独立更新文件。
- `font/ui.bin` 供暂停菜单使用，保留脚本提取的字体许可证。脚本不生成全部 Switch 原生宿主和诊断样例，须另按第 3 节准备。
- `profiles.json` 是元数据而不是完整游戏 Profile ZIP。首次转换按界面提示导入 [alpha06 官方兼容配置 ZIP](https://github.com/zFitness/nx2androidX/releases/download/v0.4.1-alpha06/nx2arm-profiles-r1-bf1e4edd.zip)。可接受同一 alpha06 发布页上经校验的兼容配置版本；导入流程按 SHA-256 识别并可切回上一份配置，保留已转换游戏与存档。不要仅因文件名相同就忽略版本和哈希。

### alpha07 是独立发布，不是内置升级包

[官方 v0.4.1-alpha07](https://github.com/zFitness/nx2arm/releases/tag/v0.4.1-alpha07) 提供独立 Android APK、带配置的 ARM64 Linux AppImage 及清单、独立 Profile ZIP。根据 [更新与回退](horizon-updates.md)，alpha07 APK 新增 `assets/configs/edge`，包含编译及原生宿主补丁。当前 alpha06 提取脚本并未适配、验证该构建包；不能通过改哈希、覆盖三个 `.pkg` 或单独导入 alpha07 Profile ZIP 完成内置升级。

独立版 alpha06 → alpha07 的真机覆盖升级已由 26 版发布说明记录。Horizon 内置版本仍是 alpha06。若要升级内置环境，需另行适配提取、编译配置、宿主、Profile 兼容及数据迁移，重新打包完整 APK，再验证环境初始化、转换、出帧和回归；Lab 覆盖层不能代替这些步骤。

## 5. 花生（Peanuts Native）：安装后的可选外部运行环境

花生不是 Horizon 的 Gradle 子模块、预编译库或内置工具链。构建 Horizon 不需要下载其 APK。安装 Horizon 后，在 **Switch → 运行环境** 或 **更多 → 更新 → 上游组件** 的花生入口检查官方版本，按 Android 安装器提示确认安装或更新，也可从 [Peanuts Native 官方 Releases](https://github.com/igawa6/peanuts-native/releases) 取得安装包。

Horizon 的 `PeanutsInstaller` 安装入口要求 Android 13（API 33）及以上、ARM64 与 Adreno 设备；这是该入口的支持条件，不代表所有满足条件的设备、游戏或驱动均已验证。上游如有额外要求，以其发布说明为准。

源码中的接入契约：

- 包名 `dev.nxnative.android.peanuts`，导出的启动 Activity 为 `dev.peanuts.launch.LaunchActivity`。
- `HorizonComponents.kt` 从官方 Release 获取匹配的 APK 元数据、下载地址、大小和 SHA-256；`PeanutsInstaller.kt` 检查 APK 包名、版本、固定发布签名、导出 Activity 及已安装版本，保留系统安装确认。安装失败时应核对来源、签名、版本和设备条件，不绕过校验。
- 在花生中选择 **设置 → 游戏库 → 添加目录 → Frontend**，再在 Horizon 授权同一共享目录。Horizon 可识别 `.nutshell` 标记或选中目录直接包含的 `.nup` 文件；可确认的 16 位 Title ID 用于合并 Switch 游戏卡片，多入口可独立选择。游戏准备及存档由花生自身管理，Horizon 只访问获授权的目录和启动入口。

内置 nx2Arm 与花生可以各自启用或停用、并存；停用运行环境不是卸载 APK，也不应理解为清除游戏与存档。花生正式游戏游玩在本预览版发布记录中仍待补测。详见 [游戏库说明](horizon-game-library.md)。

## 6. 执行本地 APK 构建与校验

### 路径 A：完整运行时准备与 debug 打包

确认第 3、4 节中所需的额外输入、SDK、Docker 和子模块已经就绪，在仓库根目录执行：

```bash
# JAVA_HOME、ANDROID_HOME 已指向真实安装目录。
# 读取本源码的 CI NDK 固定值，避免脚本自动选取其他已安装版本。
. tools/ci/toolchains.env
export DROIDDECK_NDK_VERSION="$CI_ANDROID_NDK_VERSION"
test -d "$ANDROID_HOME/ndk/$DROIDDECK_NDK_VERSION"

DROIDDECK_GITHUB_REPOSITORY=Droid-Deck/DroidDeck \
DROIDDECK_CI_COMPONENTS=0 \
DROIDDECK_BUILD_VARIANT=debug \
  bash tools/build_local.sh
```

如果根据既有交接输入选择历史 r27d，则将 `DROIDDECK_NDK_VERSION` 明确设为 `27.3.13750724`，并在后续 Gradle 命令使用同一值；需要重新核对与当前源码的兼容性和生成物，不能声称该路径已经在新主机验证。

`tools/build_local.sh` 会准备/下载运行组件、生成 add-on packs、记录运行时输入、调用 Gradle `assembleDebug`，并检查 APK 中的会话脚本、运行时文件、原生库、ZIP 对齐和签名。默认输出为 `app/build/outputs/apk/debug/app-debug.apk`。脚本明确拒绝 `DROIDDECK_BUILD_VARIANT=release`；即使 Gradle 定义了 release build type，也不要把 `assembleRelease` 当作内置 Switch 完整发行路径。

`DROIDDECK_CI_COMPONENTS=0` 禁用 main CI prepared-components 工件的复用，不代表完全不下载外部二进制；脚本仍使用锁定的上游下载和本地缓存。Horizon 仓库未启用上游 CI 发布工作流，不能假设存在 Horizon 自己的 CI 工件。此命令沿用历史指南的 DroidDeck 上游仓库参数，不会把构建结果发布到该仓库。`DROIDDECK_SKIP_RUST=1` 是缩减构建选项，不用于宣称完整商店功能。

### 路径 B：已有完整、匹配的运行时输入，只构建 Android 层

适用于已完成准备流程的工作区或经核验的交接输入。`app/build/runtime-inputs.json` 记录运行时来源文件指纹及输出 SHA-256；不能只拷贝清单而不拷贝对应实际文件。

```bash
# DROIDDECK_NDK_VERSION 与准备输入时的版本一致。
python3 tools/release/runtime_inputs.py verify
./gradlew -PndkVersion="$DROIDDECK_NDK_VERSION" :app:assembleDebug
```

`packageDebug` / `packageRelease` 依赖 `verifyRuntimeInputs`；如果出现未准备、来源变更、文件缺失、哈希不一致等错误，应重新准备或核对相应输入。`-PallowStaleRuntime=true`（或 `local.properties` 的 `droiddeck.allowStaleRuntime=true`）仅允许来源指纹不一致时发出警告，不豁免输出哈希和文件集合校验；只适用于明确记录风险的临时开发测试，不用于完整发行验收。不要通过重新生成清单掩盖来源不明的产物。

### 签名、产物与安装

Gradle debug 签名配置会在存在时使用 `-PhorizonSigningKeystore=...` 指定的文件；未指定时尝试 `../../.horizon-build/android-user/debug.keystore`（相对仓库根目录），不存在则使用 Android 默认 debug keystore。指定自有开发密钥时应满足当前 debug 签名配置的格式与凭证要求；例如在路径 B 命令增加 `-PhorizonSigningKeystore=/path/to/debug.keystore`。`tools/build_local.sh` 保留 Gradle 生成的签名，不执行额外重签。

发布版覆盖安装必须保持应用包名和签名一致，并符合 Android 的版本号规则。维护者的原测试 APK 私钥不在公开仓库；`keystore/release-signer.sha256` 仅是签名指纹，不是签名密钥。不同签名的开发包不能直接覆盖官方安装，不要为测试而贸然卸载并丢失设备数据。后续稳定版、预览版及恢复包的版本与命名约定见 [更新与回退](horizon-updates.md)。

在安装之前建议按实际 Build Tools 路径执行下列检查（路径 A 已包含多数检查；路径 B 需要自行补齐）：

```bash
APK=app/build/outputs/apk/debug/app-debug.apk
python3 tools/release/check_session_assets.py "$APK"
python3 tools/release/runtime_inputs.py apk "$APK"
"$ANDROID_HOME/build-tools/35.0.0/zipalign" -c -P 16 4 "$APK"
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs "$APK"
"$ANDROID_HOME/build-tools/35.0.0/aapt" dump badging "$APK"
shasum -a 256 "$APK"
```

另需检查 NDK `llvm-readelf` 与 `tools/release/check_android_libraries.py` 的原生库/ABI 校验（路径 A 自动执行）。对内置 Switch 功能单独核对 APK 内 `assets/horizon/sx-builds/` 的三个 `.pkg`、`build-id`、`profiles.json`、`assets/font/ui.bin`、`lib/arm64-v8a/` 的对应宿主库，并验证设备端环境和实际入口。Linux 运行时清单校验通过，并不等于 Switch 资产、宿主、游戏出帧或 16 KiB 页设备兼容性均已验证。

## 7. 上游组件中心与 Lab 构建

### 哪些更新不需要重新构建 Horizon

**更多 → 更新** 分开管理 Horizon 本体和上游组件。当前提供手动检查、自动检查提示、空闲时更新兼容 PC 运行环境等策略。外部运行环境 APK 保留 Android 安装确认，首次下载 PC 环境仍走初始化设置。

| 更新对象 | 当前 26 版处理方式 |
| --- | --- |
| 花生 | 官方独立 APK 的安装或升级，见第 5 节。 |
| nx2Arm | 展示官方发布；alpha06 兼容配置 ZIP 可导入/回退；alpha07 完整 APK 走官方独立安装。内置工具链和宿主更新需重新构建 Horizon。 |
| DroidDeck 运行组件 | 由 `ComponentsManager` 管理，在更新页进入组件管理，导入兼容 `.wcp`，选择应用于相应 Proton 或游戏，必要时切回原组件。运行组件更新不是 Android 应用源码更新。 |
| DroidDeck 源码功能 | `HorizonComponents.kt` 以 `0.7.11` 为上游版本比较基准，浏览官方提交及 PR；源码基线的历史追溯见 README 中的固定 DroidDeck 提交。已适配的 #3484 可走 Lab，其他提交需 Dev Harness/Agent 判断兼容性；涉及 Manifest、Gradle、原生代码等必须重新打包完整 APK。 |

### Lab 是匹配安装的设备端代码/资源覆盖层

Lab 不安装或重签基础 APK。需要 Android 11（API 30）及以上、已安装且由**已提交源码**构建的基础 APK、匹配的 Horizon checkout、设备内 Linux/Dev Harness 构建工具与可用的本机无线调试 ADB。不要在不匹配的 DroidDeck 原版源码上直接编译 Horizon 的 Lab。

1. 在 **Dev Harness → Build tools** 安装工具链，将与已安装 APK 的 `apkCommit` 一致的 Horizon 源码置于设备 Linux 环境的 `~/Horizon`。工具安装包含 JDK 17、SDK 34、Build Tools 35.0.0，以及通过 qemu-user 运行的 x86-64 `aapt2`。也可按 [Lab 原说明](lab-builds.md) 从匹配 checkout 执行 `tools/agent/setup`。
2. 在此 checkout 上进行适配并检查 `git status`。Lab 构建基于提交，要求 HEAD 以安装包对应提交为祖先，且没有未提交的受跟踪文件改动。由 dirty 源码构建的 Horizon 基础 APK 必须先换成由已提交源码构建的基础包。提交由开发者审阅后在本地完成，不要求推送远程。
3. 在设备内 Linux 终端执行以下命令中的一种；`--prepare` 仅预热构建缓存，`--no-restart` 生成待启用覆盖层：

   ```bash
   cd ~/Horizon
   dd-lab-build --prepare
   dd-lab-build --no-restart
   ```

   手工运行时若没有 Dev Harness 提供的目标包环境，应显式指定 `DROIDDECK_PACKAGE=org.projecthorizon.integrated.p3.integration.frontend`，并检查 `adb devices` / `ADB_SERIAL`。已适配的固件构建时间功能（[DroidDeck PR #3484](https://github.com/Droid-Deck/DroidDeck/pull/3484)）可在匹配 checkout 执行 `dd-lab-build --no-restart --firmware-report`，或从更新页选择。该特殊参数会尝试应用 `tools/agent/horizon-upstream-firmware.patch` 并在本地提交对应文件；提前审阅补丁、确认 Git 作者身份及适配范围。
4. 保存桌面工作，在更新页启用待用 Lab；脚本生成 `overlay.apk`（资源与 dex）和 `overlay.json`，暂存于应用 `files/lab/next`，下次启动加载。脚本按安装包选择任务：debug 使用 `processDebugResources` / `mergeProjectDexDebug`，release 使用 `processReleaseResources` / `mergeDexRelease`；跳过 Rust 与 MaliBridge 构建。基础 APK 的 commit 与安装路径均须匹配。可从更新页停用或切换已保存的同安装构建；当前实现保留最近 12 个历史构建，并有异常启动保护。

Lab 不能替换 Manifest、`cpp`、`jniLibs`、Rust、Gradle 配置、`App`、`AppLanguage`、`LabOverlay` 自身，也不用于替换工具链、宿主、运行时资产或签名。此类变更走完整 APK；不能仅依赖脚本的文件名过滤来判定所有源码变更均适合覆盖。若 ADB 或设备构建失败，先检查 `~/.cache/dd-lab-build.json` 和 `~/.cache/dd-lab-build.log` 的本次时间与实际错误。升级基础 APK 后须重新核对 Lab 匹配关系。**本预览版 Lab 设备端完整构建及启用尚待实机补测**，以上为当前代码所实现的流程。

## 8. Watt Toolkit 与其他可选输入

Watt Toolkit 用于 Steam 网页加速，不是花生、nx2Arm 或 Lab 的必要输入。`tools/watt/prepare_payload.py` 需要固定哈希的 3.3.0 Linux ARM64 归档、ARM64 兼容库、Ubuntu ARM64 Xvfb / NSS `certutil`、相关许可证及脚本资产，所有参数可通过 `python3 tools/watt/prepare_payload.py --help` 查看。兼容库源码及 PowerShell 构建命令位于 `tools/linuxfs/watt/`。

输出指定为 `app/build/prepared-assets/watt/watt-toolkit-3.3.0-aarch64.tar.zst`。Gradle 会将预备资产并入 `runtimeAssets`。若要求 APK 包含完整 Watt 入口，构建时加 `-PrequireWattPayload=true`；此检查同时要求归档、`watt-start` 和 `watt.desktop` 存在且非空。未准备该可选载荷不应宣称网页加速功能已经可用。

## 9. 可复现范围与待验收事项

- 公开的 3.2.0.26 预览 APK 使用了预备组件和本地生成输入。旧版 3.2.0.24 指南已明确无法据此从空白主机完整重建；该限制在 3.2.0.26 仍然保留。尤其是部分 Android 原生库、Switch 宿主及历史诊断输入、各上游固定下载的可用性，以及不同 NDK 的兼容性，须实际验证。不能把 APK 已发布、脚本存在或源码可读等同于完整可复现构建。
- [26 版发布说明](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/v3.2.0.26-preview) 记录了 OPPO Pad 3 Pro（ColorOS 16 / Android 16）上的独立 nx2Arm alpha06 → alpha07 覆盖升级，以及 Steam 部分系统按键行为验证。它不是花生正式游戏游玩、内置 alpha07 或 Lab 设备端构建通过的证据。
- 内置 nx2Arm 应分别验收工具链解包、Profile 导入/回退、宿主加载及实际游戏转换/出帧；双环境应验收独立启停、授权目录扫描、Title ID 合并、选择与返回；组件中心应验收来源校验、安装确认与回退；Lab 应验收待启用、重启加载、停用及基础 APK 更新后的匹配保护。不同设备与 16 KiB 页设备兼容性仍需实测。
- 发布记录中的 `Project-Horizon-3.2.0.26-arm64.apk` SHA-256 为 `1c6f81d25b46d1c0f2e59b8b9c7f419593bbe73e38a1daa7868ce1bbb0072bb4`。这是上游发布页记录的原 APK 哈希，并非本地重建的哈希；自行签名或重新构建的 APK 不应预期与其字节一致。
- 维护者需继续保管原签名、构建清单和可合法分发的额外输入。公开仓库不包含完整发布工作流、发布私钥、全部运行时大包及历史设备数据；不提供游戏、授权文件或个人存档。

## 10. 源码核对入口

- [README](../README.md)、[更新与回退](horizon-updates.md)、[游戏库说明](horizon-game-library.md)、[Dev Harness / Lab 构建](lab-builds.md)。其中 README 与游戏库中的旧版构建描述属于历史记录；当前工具链及构建入口以本提交实际脚本为准。
- [Android 构建](../app/build.gradle)、[固定 NDK](../tools/ci/toolchains.env)、[本地构建脚本](../tools/build_local.sh)、[运行时输入校验](../tools/release/runtime_inputs.py)、[运行组件准备](../tools/components/README.md)。
- [nx2Arm 提取脚本](../tools/release/stage_nx2arm.py)、[内置环境](../app/src/debug/java/com/nx/android/data/Env.kt)、[Profile 导入服务](../app/src/debug/java/org/projecthorizon/sx/SxBuildService.kt)。
- [上游组件元数据](../app/src/main/java/com/droiddeck/launcher/update/HorizonComponents.kt)、[花生安装校验](../app/src/main/java/com/droiddeck/launcher/update/PeanutsInstaller.kt)、[花生运行入口](../app/src/main/java/org/projecthorizon/library/PeanutsRuntime.kt)、[Lab 构建脚本](../tools/agent/dd-lab-build)、[Lab 覆盖层](../app/src/main/java/com/droiddeck/launcher/lab/LabOverlay.kt)。
