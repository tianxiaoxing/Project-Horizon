# Horizon Native Runtime

[0.37-test](docs/HNR-0.37-test.md) is an independent experimental branch of Project Horizon. On an OPPO Pad 3 Pro the same Android Vulkan path runs Tears of the Kingdom in the opening underground area and Tomodachi Life to its time prompt. At 720p, a 30-second movement sample averaged 28.96 displayed FPS with interpolation disabled and 59.44 with it enabled. The latter includes generated frames. Integration with the main launcher remains future work.

[0.36-test](docs/HNR-0.36-test.md) uses the OPPO Pad 3 Pro (Adreno 750, system Vulkan driver) as the primary Android performance and compatibility reference. HNR reads a complete local XCI directly from a read-only Android document descriptor. On this GPU it optimizes SPIR-V before pipeline compilation. The physical tablet reached the playable opening of Tears of the Kingdom, accepted both virtual sticks and returned to the HNR desktop on Exit.

[0.35-test](docs/HNR-0.35-test.md) runs an Android port of the Kenji-NX guest and Vulkan backend inside HNR. Long-press a retail title and choose 本机 Vulkan 启动 to use local GPU command processing, HNR texture conversion and SPIR-V resource linking. This experimental path has separate saves and accepts the base game alone. Prior suyu modes remain selectable. The signed APK reached the playable opening of Tears of the Kingdom on an Android 15 x86_64 virtual device using software Vulkan. Touch controls moved the player and the camera, and Exit returned to HNR. See 0.36 for physical Adreno 750 results.

[0.34-test](docs/HNR-0.34-test.md) adds HNR block-linear texture conversion, SPIR-V resource linking and optional Vulkan presentation on Android. A separate Kenji-NX Windows test host used these resources in a live Tears of the Kingdom v1.0.0 session, including movement, camera control and shutdown. The 0.34 APK ran retail games with suyu. The new display option takes completed XRGB frames. Android device performance and standalone gameplay without suyu remain unverified.

[0.33.1-test](docs/HNR-0.33.1-test.md) adds one-tap copying of the current launch report in error dialogs and removes the 150 MiB Java heap requirement for the independent NVN probe. It streams verified blocks into one temporary native image. Both supported programs passed on an Android virtual device with 24 MiB and 64 MiB managed heaps. This covers the offscreen probe only.

[0.33-test](docs/HNR-0.33-test.md) executes the original NVN procedure loader, regional clear and submission routines from two verified Tears of the Kingdom revisions. HNR checks two Vulkan submissions on the same offscreen target without loading suyu. The test supplies the object state and inputs. Full game sessions still use the bundled core. Android virtual-device tests passed, physical Adreno testing is pending.

[0.32-test](docs/HNR-0.32-test.md) routes the tested libnx applications' own framebuffer requests through HNR nvdrv, NvMap and VI. A reusable Vulkan compute pipeline converts tiled RGBA8 frames. The original hbmenu still uses its graphics bridge. Commercial games still render in the bundled core. Android virtual-device tests passed, physical Adreno verification is pending.

[0.31-test](docs/HNR-0.31-test.md) focuses the home screen on games, adds player profiles with independent save directories, and distinguishes hiding a tile from uninstalling software. The controller icon opens a multi-touch practice screen with size and opacity controls. Loading screens follow core frame reports. Commercial games still need phone testing.

[0.30-test](docs/HNR-0.30-test.md) adds resumable foreground downloads for Baidu and Quark. Two 16 GiB synthetic transfers were written to Android storage with interruption and recovery. Large-file grants for real drive accounts remain untested.

[0.29-test](docs/HNR-0.29-test.md) adds in-app Baidu and Quark sign-in, drive folders, cover previews and verified local writes. Live account access, large remote downloads and phone compatibility are unverified.

[0.28-test](docs/HNR-0.28-test.md) adds an Android document-provider game library with on-demand downloads to a chosen folder, plus embedded Control icons for supported local titles. A live cloud account and physical phone remain untested.

[0.27-test](docs/HNR-0.27-test.md) adds a persistent game folder, user-supplied menu resources, media-volume playback, background Surface pause and frame diagnostics. The Android desktop remains the recovery UI. Physical Adreno 840 graphics verification is pending.

[0.26-test](docs/HNR-0.26-test.md) inspects PFS0 contents independently of Android display names, detects update-only tickets and expands NSZ into a verified, private NSP cache on ARM64. Physical-device testing of the reported game remains open.

[0.25-test](docs/HNR-0.25-test.md) probes game headers before choosing a loader, installs the supplied 23.5.0 firmware from either ZIP, and adds an experimental qlaunch entry, desktop sound and haptics. Native HOME and retail gameplay remain unverified.

[0.24-test](docs/HNR-0.24-test.md) adds Android display reconnection, core timing negotiation and local session reports for phone testing. Retail gameplay on a physical device remains unverified.

[0.23-dev](docs/HNR-0.23-dev.md) adds local key validation, firmware ZIP import, explicit single-session updates and BGRA8 Vulkan checks. No commercial title has passed physical-device gameplay testing.

[0.22-dev](docs/HNR-0.22-dev.md) changes Android document loading, Vulkan startup, ARM64 presentation and session shutdown. No commercial title has been verified on physical Android hardware.

[0.21-dev](docs/HNR-0.21-dev.md) embeds an experimental ARM64 full-image loader in the same app. Commercial gameplay remains unverified. 0.20 remains the last tested homebrew release.

0.20 launches [two open-source games](docs/HNR-0.20.md) directly from the Android desktop. The local APK bundles 2048 as an unsigned plaintext NSP and Orbit Pong as an unsigned plaintext XCI. Both use the original ARM64 segments of upstream homebrew releases. This build has no retail game support. Run `python android/tests/package_games.py` with the inputs documented in the script before building.

0.19 adds the Android [Horizon desktop](docs/HNR-0.19.md), a verified ARM64 boot path through the supplied atmosphere/hbl.nsp and an EdiZon SE 3.8.37 configuration and About flow. Set HNR_PACK to the original integration ZIP before building the local compatibility APK. Retail XCI/NSP games are unsupported.

0.18 boots the unmodified Switchbrew nx-hbmenu 3.6.1 release as an ARM64 guest. The menu reads Npad input, draws its own frames and passes the selected NRO back through NextLoadPath. HNR restarts the original menu after the program exits. Build with `android/Build.ps1 -Compatibility`. See the [menu implementation](samples/hbmenu/README.md) and the [Android round-trip test](android/tests/HbMenu-RoundTrip.ps1).

0.16 compatibility APK, Display Journal and private system saves: [build instructions, source mapping and runtime status](docs/ATMOSPHERE-INTEGRATION-0.16.md).

Independent Android NRO compatibility runtime. Versions 0.14 and 0.15 add directory operations, Android Surface presentation and optional Unicorn-backed execution of standard NROs. See outputs/ANDROID-HOMEBREW-COMPAT.md. Version 0.13 adds persistent private program volumes through Horizon `fsp-srv` domain IPC. Version 0.12 runs a freestanding C homebrew probe using a read-only hbloader-style startup configuration and a guest return address. Version 0.11 added AutoSelect and waitable Horizon `audout:u` completion driven by AudioTrack playback progress. The app also supports 48 kHz stereo output, guest-frame rendering through Vulkan or software, directional input, program import and cooperative stop. ARM64 executes validated register arithmetic in write-then-execute mappings, and x86_64 interprets that subset. C++ validates guest memory and dispatches system calls.

On Windows, the signed APK is built with `pwsh -NoProfile -File android/Build.ps1`. Prepare the pinned JDK, Android platform and Build Tools as listed in `outputs/ANDROID-RESEARCH.md`, and run `pwsh -NoProfile -File android/Setup-Native.ps1` for the pinned NDK, CMake and Kotlin compiler. The tools, signing files, caches and results are stored inside HNR. Use `android/` as the Android Studio Gradle project (Gradle 8.13, JDK 17 and SDK 36). Prepare the NRO assets with `android/Build.ps1 -AssetsOnly` before an IDE build.

See `docs/M0-M4.md` for scope, upstream evaluation and the adapter boundary. See `outputs/ANDROID-PRIVATE-STORAGE.md`, `outputs/ANDROID-HOMEBREW-ENTRY.md` and `outputs/ANDROID-AUDIO-EVENTS.md` for execution evidence and the remaining compatibility work.

## Original host research baseline

Run `pwsh -NoProfile -File tests/Run.ps1` from this repository. PowerShell 7 compiles `src/Core.cs` through its bundled C# compiler; no package restore or SDK download. Outputs contain reproducible JSON evidence and our MIT-licensed synthetic NRO-shaped sample. The sample uses a deliberate custom entry at 0x80; no general NRO startup ABI is claimed.

Implemented: strict canonical NRO subset parser; immutable program images; bounded MOVZ/SVC interpreter; ExitProcess interception; explicit faults; lifecycle events; cooperative stop; digest-scoped in-memory saves; deterministic malformed-input corpus. Unsupported instructions (including system registers), SVCs, MOD0 and metadata fail closed. Guest words are never called as host instructions. This does not prove arbitrary NRO safety or compatibility.

See `docs/API-v1.md`, `outputs/RESEARCH-REPORT.md` and `outputs/test-results.json`. No Android device operations are part of these scripts.
