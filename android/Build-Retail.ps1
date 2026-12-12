# SPDX-License-Identifier: MIT
param([Parameter(Mandatory)][string]$BuildDir)
$ErrorActionPreference='Stop'
$work=Join-Path (Split-Path $PSScriptRoot -Parent) 'work/021'
$zip=Join-Path $work 'libretro.zip'
$header=Join-Path $work 'libretro.h'
$release='https://github.com/suyu-emu/suyu-main/releases/download/v0.1.4/suyu-libretro-android-arm64.zip'
if (!(Test-Path -LiteralPath $zip) -or
    (Get-FileHash -LiteralPath $zip).Hash -ne '22e10216d64bb66a85529336592abd1d4139d5f775c140712527a0b5a18643d8') {
    throw "Expected $release at $zip"
}
if (!(Test-Path -LiteralPath $header) -or
    (Get-FileHash -LiteralPath $header).Hash -ne '213f1c8d948cb6f23440c7a8896d1d5eaac7cfda5c39e0e7116d55c3f9b3078b') {
    throw "Expected v0.1.4 src/libretro_core/libretro.h at $header"
}
New-Item -ItemType Directory -Force "$BuildDir/assets/suyu/LICENSES" | Out-Null
$abi=New-Item -ItemType Directory -Force "$BuildDir/lib/arm64-v8a"
$library=Join-Path $abi.FullName 'libhnr_suyu.so'
$bundle=[IO.Compression.ZipFile]::OpenRead($zip)
try {
    foreach ($entry in $bundle.Entries) {
        if ($entry.FullName -eq 'suyu_libretro_android.so') {
            $out=$library
        } elseif ($entry.FullName -match '^(LICENSES/)?[A-Za-z0-9.-]+[.]txt$') {
            $out=Join-Path "$BuildDir/assets/suyu" $entry.FullName
        } else { continue }
        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,$out,$true)
    }
} finally { $bundle.Dispose() }
if ((Get-FileHash -LiteralPath $library).Hash -ne '1e77cdcce024d29641d67db01bcec26e9f89f92d7bb4ac711d1e026a01e3c05b') {
    throw 'Unexpected ARM64 libretro core'
}
