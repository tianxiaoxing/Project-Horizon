param([Parameter(Mandatory)][string]$BuildDir)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$bin = "$root/work/native-toolchain/android-ndk-r28c/toolchains/llvm/prebuilt/windows-x86_64/bin"
$upstream="$root/work/homebrew-upstream/upstream-hbmenu/hbmenu.nro"
if ((Get-FileHash -LiteralPath $upstream).Hash -ne '6CF6D130515723EBE0041C2479420CAF9726895087439FF7B2E528C2ED39C100') {
    throw 'Expected the original nx-hbmenu v3.6.1 release'
}
Copy-Item -LiteralPath $upstream -Destination "$BuildDir/assets/hbmenu.nro"
Copy-Item -LiteralPath "$root/samples/hbmenu/LICENSE.md" -Destination "$BuildDir/assets/hbmenu-LICENSE.txt"
Copy-Item "$root/samples/hbmenu/hnr-keys.ttf" "$BuildDir/assets/hnr-keys.ttf"
$oldMenu = Join-Path $BuildDir 'assets/hnr-hbmenu.nro'
if (Test-Path -LiteralPath $oldMenu) { Remove-Item -LiteralPath $oldMenu }

& "$bin/clang.exe" --target=aarch64-linux-android26 -O2 -ffreestanding -fno-stack-protector -ffunction-sections -fdata-sections -c "$root/samples/pocket-maze/maze.c" -o "$BuildDir/pocket-maze.o"
if ($LASTEXITCODE) { throw 'Maze compile failed' }
& "$bin/ld.lld.exe" -static --gc-sections --no-undefined -T "$root/samples/display-journal/image.ld" --oformat=binary "$BuildDir/pocket-maze.o" "$BuildDir/journal-memory.o" -o "$BuildDir/assets/pocket-maze.nro"
if ($LASTEXITCODE) { throw 'Maze link failed' }
