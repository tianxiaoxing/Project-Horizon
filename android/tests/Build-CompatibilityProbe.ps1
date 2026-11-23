param([ValidateSet('x86_64','arm64-v8a')][string]$Abi = 'x86_64', [switch]$FetchUpstream)
$ErrorActionPreference = 'Stop'
$hnrRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$cache = (New-Item -ItemType Directory -Force "$hnrRoot/work/homebrew-upstream").FullName.Replace('\','/')
$toolDir = "$hnrRoot/work/native-toolchain"
$ndk = "$toolDir/android-ndk-r28c"
$llvm = "$ndk/toolchains/llvm/prebuilt/windows-x86_64/bin"
$cmake = "$toolDir/cmake-3.22.1/bin/cmake.exe"
$ninja = "$toolDir/cmake-3.22.1/bin/ninja.exe"
$gitRoot = Split-Path (Split-Path (Get-Command git).Source -Parent) -Parent
$gitPosix = Join-Path $gitRoot 'usr/bin'
if (!(Test-Path -LiteralPath "$gitPosix/sh.exe")) { throw 'Git for Windows shell is required' }
$env:PATH = "$gitPosix;$env:PATH"
$env:STRINGS = (Resolve-Path "$llvm/llvm-strings.exe").Path.Replace('\','/')
# Unicorn builds with its own GLib compatibility layer and needs no pkg-config packages.
$env:PKG_CONFIG = 'true'
function RunProbe($program, [string[]]$arguments) {
    & $program @arguments
    if ($LASTEXITCODE) { throw "$program failed with exit $LASTEXITCODE" }
}
function FetchPinned($uri, $destination, $digest) {
    if (!(Test-Path -LiteralPath $destination)) {
        RunProbe curl.exe @('-fsSL','--retry','2','--connect-timeout','15',$uri,'-o',"$destination.download")
        if ((Get-FileHash -LiteralPath "$destination.download").Hash -ne $digest) {
            throw "Downloaded archive checksum mismatch: $destination"
        }
        Move-Item -LiteralPath "$destination.download" -Destination $destination
    }
    if ((Get-FileHash -LiteralPath $destination).Hash -ne $digest) { throw "Archive checksum mismatch: $destination" }
}
$archive = "$cache/unicorn-2.1.4.tar.gz"
FetchPinned 'https://codeload.github.com/unicorn-engine/unicorn/tar.gz/refs/tags/2.1.4' $archive 'EA8863F095A0136388694E5A6063AFD9BB7650E30243DD6251AF59C5CE5601F4'
$engine = "$cache/unicorn-2.1.4"
if (!(Test-Path -LiteralPath "$engine/CMakeLists.txt")) { RunProbe tar.exe @('-xf',$archive,'-C',$cache) }
$build = "$cache/engine-$Abi"
RunProbe $cmake @('-G','Ninja','-S',$engine,'-B',$build,"-DCMAKE_MAKE_PROGRAM=$ninja",
    "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake","-DANDROID_ABI=$Abi",'-DANDROID_PLATFORM=android-26',
    '-DUNICORN_ARCH=aarch64','-DUNICORN_BUILD_TESTS=OFF','-DUNICORN_INSTALL=OFF','-DUNICORN_LEGACY_STATIC_ARCHIVE=OFF',
    '-DBUILD_SHARED_LIBS=ON','-DCMAKE_BUILD_TYPE=Release')
if (!(Test-Path -LiteralPath "$build/config-host.h")) { throw 'Unicorn did not generate its host configuration' }
RunProbe $cmake @('--build',$build,'--parallel','4','--target','unicorn')
$target = if ($Abi -eq 'arm64-v8a') { 'aarch64-linux-android26' } else { 'x86_64-linux-android26' }
$native = "$hnrRoot/android/native"
RunProbe "$llvm/clang++.exe" @("--target=$target",'-std=c++17','-O2','-Wall','-Wextra','-Werror','-static-libstdc++',
    '-DHNR_ENABLE_COMPAT_CPU',"-I$native","-I$engine/include","$native/runtime.cpp","$native/compat_cpu.cpp",
    "$native/hipc.cpp","$native/relocate.cpp","$native/graphics.cpp","$native/media.cpp","$native/storage.cpp",
    "$PSScriptRoot/CompatibilityProbe.cpp","$build/libunicorn.so",'-o',"$build/hnr-compat-probe")

if ($FetchUpstream) {
    $hbmenu = "$cache/nx-hbmenu_v3.6.1.zip"
    FetchPinned 'https://github.com/switchbrew/nx-hbmenu/releases/download/v3.6.1/nx-hbmenu_v3.6.1.zip' $hbmenu '4790C58FDD75C4BCC644FA8135FA11C380CB3EBAF685E400E336031972410EE7'
    Expand-Archive -LiteralPath $hbmenu -DestinationPath "$cache/upstream-hbmenu" -Force
    if ((Get-FileHash "$cache/upstream-hbmenu/hbmenu.nro").Hash -ne '6CF6D130515723EBE0041C2479420CAF9726895087439FF7B2E528C2ED39C100') {
        throw 'Upstream NRO checksum mismatch'
    }
}
