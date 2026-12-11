param([Parameter(Mandatory)][string]$BuildDir)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$cache = (New-Item -ItemType Directory -Force "$root/work/homebrew-upstream").FullName
$archive = "$cache/libnx-4.12.0.tar.gz"
$digest = '1665209994D67B4B236D80FA200499853473A7E2BB502D5045D00FC0170F90EF'
if (!(Test-Path -LiteralPath $archive)) {
    & curl.exe -fsSL --retry 2 'https://codeload.github.com/switchbrew/libnx/tar.gz/refs/tags/v4.12.0' -o "$archive.download"
    if ($LASTEXITCODE -or (Get-FileHash "$archive.download").Hash -ne $digest) { throw 'libnx download failed verification' }
    Move-Item -LiteralPath "$archive.download" -Destination $archive
}
if ((Get-FileHash -LiteralPath $archive).Hash -ne $digest) { throw 'Unexpected libnx source' }
$upstream = "$cache/libnx-4.12.0"
& tar.exe -xf $archive -C $cache
if ($LASTEXITCODE) { throw 'Could not unpack libnx' }
$bin = "$root/work/native-toolchain/android-ndk-r28c/toolchains/llvm/prebuilt/windows-x86_64/bin"
$sample = "$root/samples/display-journal"
$flags = @('--target=aarch64-linux-android26','-std=gnu2x','-Os','-ffreestanding','-ffunction-sections','-fdata-sections',
    '-fno-stack-protector','-fno-unwind-tables','-fno-asynchronous-unwind-tables','-fno-builtin','-DNDEBUG',
    "-I$upstream/nx/include")
$objects = @()
foreach ($source in @("$sample/journal.c","$sample/memory.c","$upstream/nx/source/kernel/svc.s")) {
    $object = Join-Path $BuildDir ("journal-" + [IO.Path]::GetFileNameWithoutExtension($source) + ".o")
    [string[]]$options = if ($source.EndsWith('.s')) { @('--target=aarch64-linux-android26') } else { $flags }
    & "$bin/clang.exe" @options -c $source -o $object
    if ($LASTEXITCODE) { throw "Guest compilation failed: $source" }
    $objects += $object
}
& "$bin/ld.lld.exe" -static --gc-sections --no-undefined -T "$sample/image.ld" --oformat=binary @objects -o "$BuildDir/assets/display-journal.nro"
if ($LASTEXITCODE) { throw 'Display Journal link failed' }
Copy-Item -LiteralPath "$upstream/LICENSE.md" -Destination "$BuildDir/assets/libnx-LICENSE.txt"
