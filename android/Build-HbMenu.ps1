param([Parameter(Mandatory)][string]$BuildDir)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$bin = "$root/work/native-toolchain/android-ndk-r28c/toolchains/llvm/prebuilt/windows-x86_64/bin"
$src = "$root/samples/hbmenu"
$objects = @()
foreach ($source in @("$src/menu.c","$src/assets.S","$root/samples/display-journal/memory.c")) {
    $object = Join-Path $BuildDir ("hbmenu-" + [IO.Path]::GetFileNameWithoutExtension($source) + ".o")
    & "$bin/clang.exe" --target=aarch64-linux-android26 -O3 -ffreestanding -fno-stack-protector -fvisibility=hidden -ffunction-sections -fdata-sections "-I$src" -c $source -o $object
    if ($LASTEXITCODE) { throw "hbmenu compile failed: $source" }
    $objects += $object
}
& "$bin/ld.lld.exe" -static --gc-sections --no-undefined -T "$src/image.ld" --oformat=binary @objects -o "$BuildDir/assets/hnr-hbmenu.nro"
if ($LASTEXITCODE) { throw 'hbmenu link failed' }
Copy-Item "$src/LICENSE.md" "$BuildDir/assets/hbmenu-LICENSE.txt"

& "$bin/clang.exe" --target=aarch64-linux-android26 -O2 -ffreestanding -fno-stack-protector -ffunction-sections -fdata-sections -c "$root/samples/pocket-maze/maze.c" -o "$BuildDir/pocket-maze.o"
if ($LASTEXITCODE) { throw 'Maze compile failed' }
& "$bin/ld.lld.exe" -static --gc-sections --no-undefined -T "$root/samples/display-journal/image.ld" --oformat=binary "$BuildDir/pocket-maze.o" "$BuildDir/hbmenu-memory.o" -o "$BuildDir/assets/pocket-maze.nro"
if ($LASTEXITCODE) { throw 'Maze link failed' }
