# Horizon Native Runtime

Independent Android NRO compatibility research. Version 0.11 adds AutoSelect and waitable Horizon `audout:u` completion driven by AudioTrack playback progress, with 48 kHz stereo output for bundled and supported imported NROs. The existing single-session Vulkan or software frames, live directional input and cooperative stop remain available. The previous NRO loader and IPC samples remain available. ARM64 executes validated register arithmetic in write-then-execute mappings, and x86_64 interprets that subset. The host implements checked guest loads and system calls. The app also keeps program import, isolated saves and the bitmap sample for its restricted fixture interpreter.

On Windows, the signed APK is built with `pwsh -NoProfile -File android/Build.ps1`. Prepare the pinned JDK, Android platform and Build Tools as listed in `outputs/ANDROID-RESEARCH.md`, and run `pwsh -NoProfile -File android/Setup-Native.ps1` for the pinned NDK, CMake and Kotlin compiler. The tools, signing files, caches and results are stored inside HNR. Use `android/` as the Android Studio Gradle project (Gradle 8.13, JDK 17 and SDK 36). Prepare the NRO assets with `android/Build.ps1 -AssetsOnly` before an IDE build.

See `docs/M0-M4.md` for scope, upstream evaluation and the adapter boundary. See `outputs/ANDROID-AUDIO-EVENTS.md` for actual execution evidence and device verification still due.

## Original host research baseline

Run `pwsh -NoProfile -File tests/Run.ps1` from this repository. PowerShell 7 compiles `src/Core.cs` through its bundled C# compiler; no package restore or SDK download. Outputs contain reproducible JSON evidence and our MIT-licensed synthetic NRO-shaped sample. The sample uses a deliberate custom entry at 0x80; no general NRO startup ABI is claimed.

Implemented: strict canonical NRO subset parser; immutable program images; bounded MOVZ/SVC interpreter; ExitProcess interception; explicit faults; lifecycle events; cooperative stop; digest-scoped in-memory saves; deterministic malformed-input corpus. Unsupported instructions (including system registers), SVCs, MOD0 and metadata fail closed. Guest words are never called as host instructions. This does not prove arbitrary NRO safety or compatibility.

See `docs/API-v1.md`, `outputs/RESEARCH-REPORT.md` and `outputs/test-results.json`. No Android device operations are part of these scripts.
