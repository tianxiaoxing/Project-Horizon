param([Parameter(Mandatory)][string]$BuildDir, [switch]$Compatibility)
$ErrorActionPreference = 'Stop'
$hnrRoot = Split-Path $PSScriptRoot -Parent
$toolDir = Join-Path $hnrRoot 'work/native-toolchain'
$ndk = Join-Path $toolDir 'android-ndk-r28c'
$sdkCMake = Join-Path $toolDir 'cmake-3.22.1/bin'
$cmake = Join-Path $sdkCMake 'cmake.exe'
$ninja = Join-Path $sdkCMake 'ninja.exe'
$toolchain = Join-Path $ndk 'build/cmake/android.toolchain.cmake'
$llvm = Join-Path $ndk 'toolchains/llvm/prebuilt/windows-x86_64/bin'
$readelf = Join-Path $llvm 'llvm-readelf.exe'
function RunNative($cmd, [string[]]$arguments) {
    & $cmd @arguments
    if ($LASTEXITCODE -ne 0) { throw "$cmd exited $LASTEXITCODE" }
}
foreach ($tool in @($cmake, $ninja, $toolchain, $readelf)) {
    if (!(Test-Path -LiteralPath $tool)) { throw "Missing pinned native tool: $tool" }
}
$engine = if ($Compatibility) { (Resolve-Path "$hnrRoot/work/homebrew-upstream").Path.Replace('\','/') } else { '' }
$lib = (New-Item -ItemType Directory -Force (Join-Path $BuildDir 'lib')).FullName
foreach ($abi in @('arm64-v8a', 'x86_64')) {
    $abiLib = (New-Item -ItemType Directory -Force (Join-Path $lib $abi)).FullName
    $cmakeBuild = Join-Path $BuildDir "native-$abi"
    RunNative $cmake @('-G','Ninja','-S',"$PSScriptRoot/native",'-B',$cmakeBuild,
        "-DCMAKE_MAKE_PROGRAM=$ninja","-DCMAKE_TOOLCHAIN_FILE=$toolchain",
        "-DANDROID_ABI=$abi",'-DANDROID_PLATFORM=android-26','-DANDROID_STL=c++_static',
        '-DCMAKE_BUILD_TYPE=Release',"-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=$abiLib","-DHNR_UNICORN_ROOT=$engine")
    RunNative $cmake @('--build',$cmakeBuild)
    $headers = RunNative $readelf @('-lW',"$abiLib/libhnr_runtime.so")
    $loads = @($headers | Where-Object { $_ -match '^\s+LOAD\s' })
    if (!$loads.Count -or ($loads | Where-Object { $_ -notmatch '\s0x4000\s*$' })) {
        throw "16 KiB ELF alignment check failed: $abi"
    }
    $headers | Select-String -Pattern '^\s+LOAD\s'
    if ($Compatibility) {
        $engineLibrary = "$engine/engine-$abi/libunicorn.so"
        $engineHeaders = RunNative $readelf @('-lW',$engineLibrary)
        $engineLoads = @($engineHeaders | Where-Object { $_ -match '^\s+LOAD\s' })
        if (!$engineLoads.Count -or ($engineLoads | Where-Object { $_ -notmatch '\s0x4000\s*$' })) {
            throw "Unicorn 16 KiB ELF alignment check failed: $abi"
        }
        RunNative (Join-Path $llvm 'llvm-strip.exe') @('--strip-debug','-o',"$abiLib/libunicorn.so",$engineLibrary)
    }
}

$BuildDir = (Resolve-Path -LiteralPath $BuildDir).Path
$clang = Join-Path $llvm 'clang.exe'
$objcopy = Join-Path $llvm 'llvm-objcopy.exe'
$checkObject = Join-Path $BuildDir 'native-boot-check.o'
RunNative $clang @('--target=aarch64-linux-android26','-O2','-ffreestanding','-fno-unwind-tables',
    '-fno-asynchronous-unwind-tables','-fno-stack-protector','-c',
    "$hnrRoot/samples/native-boot-check.c",'-o',$checkObject)
$relocations = (RunNative $readelf @('-r',$checkObject)) -join [char]10
if ($relocations -notmatch 'There are no relocations') { throw 'Guest C probe needs unresolved relocations' }
RunNative $objcopy @('-O','binary','--only-section=.text',$checkObject,"$BuildDir/native-boot-check.bin")

Push-Location $BuildDir
try {
    $samples = @('native-exit', 'native-ipc', 'native-tls', 'native-loader', 'native-graphics', 'native-media',
        'native-audout', 'native-audout-auto', 'native-boot', 'native-storage')
    foreach ($name in $samples) {
        $guest = Join-Path $BuildDir "$name.o"
        $sample = Join-Path $BuildDir "assets/$name.nro"
        RunNative $clang @('--target=aarch64-linux-android26','-c',"$hnrRoot/samples/$name.nro.S",'-o',$guest)
        RunNative $objcopy @('-O','binary','--only-section=.rodata.hnr_nro',$guest,$sample)
        Write-Output "$name NRO SHA256: $((Get-FileHash -LiteralPath $sample -Algorithm SHA256).Hash)"
    }
} finally { Pop-Location }
