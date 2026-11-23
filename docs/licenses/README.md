# Third party runtime components

The APK contains HNR source built from this repository (MIT), Kotlin standard library 2.2.21 (Apache-2.0, JetBrains and Kotlin contributors) and the Android NDK r28c static C++ runtime. Licenses and distribution notices are in this directory. The LLVM toolchain notice is supplied unmodified and covers a wider set of tools than those linked into the APK.

Sources: [Kotlin 2.2.21](https://github.com/JetBrains/kotlin/tree/v2.2.21/libraries/stdlib), [Android NDK r28c](https://github.com/android/ndk/wiki/Changelog-r28), [LLVM license](https://llvm.org/LICENSE.txt).

The builds contain HNR-authored sample programs. libnx, nx-hbloader, Atmosphère, nxnative and Unicorn were evaluated as ABI or implementation references. This release does not redistribute their source or link their libraries.
