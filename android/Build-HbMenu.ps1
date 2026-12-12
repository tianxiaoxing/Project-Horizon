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
# Local integration build. Only the exact user-supplied NRO is included.
$edizon="$root/work/019/EdiZon.nro"
if (!(Test-Path -LiteralPath $edizon)) {
    if (!$env:HNR_PACK) { throw 'Set HNR_PACK to the integration ZIP containing switch/EdiZon/EdiZon.nro' }
    $pack=[IO.Compression.ZipFile]::OpenRead($env:HNR_PACK)
    try {
        $items=@($pack.Entries | Where-Object { $_.FullName -match '(^|/)switch/EdiZon/EdiZon[.]nro$' })
        if ($items.Count -ne 1 -or $items[0].Length -ne 14826066) { throw 'Missing expected EdiZon SE' }
        New-Item -ItemType Directory -Force "$root/work/019" | Out-Null
        [IO.Compression.ZipFileExtensions]::ExtractToFile($items[0],$edizon)
    } finally { $pack.Dispose() }
}
if ((Get-FileHash -LiteralPath $edizon).Hash -ne 'D85ECAEC9FF045BAA3A569191F94C993802A3787BBFBB83268FFEC6FE5E48EDB') {
    throw 'Unexpected EdiZon SE build'
}
Copy-Item -LiteralPath $edizon -Destination "$BuildDir/assets/EdiZon.nro"
Copy-Item "$root/samples/hbmenu/hnr-ui.ttf","$root/samples/hbmenu/hnr-ui-OFL.txt" "$BuildDir/assets/"
$bootstrap="$root/work/019/hbl.nsp"
if (!(Test-Path -LiteralPath $bootstrap)) {
    if (!$env:HNR_PACK) { throw 'Set HNR_PACK to your integration ZIP containing atmosphere/hbl.nsp' }
    $pack=[IO.Compression.ZipFile]::OpenRead($env:HNR_PACK)
    try {
        $items=@($pack.Entries | Where-Object { $_.FullName -match '(^|/)atmosphere/hbl[.]nsp$' })
        if ($items.Count -ne 1 -or $items[0].Length -ne 40946) {throw 'Expected nx-hbloader'}
        [IO.Compression.ZipFileExtensions]::ExtractToFile($items[0],$bootstrap)
    } finally { $pack.Dispose() }
}
if ((Get-FileHash -LiteralPath $bootstrap).Hash -ne '853DF8526557B82C6B2018A8A102D22E8306687415E49653530DFD9A1D603B32') {throw 'Unexpected hbl.nsp'}
Copy-Item -LiteralPath $bootstrap -Destination "$BuildDir/assets/hbl.nsp"
Copy-Item "$root/samples/hbmenu/hbloader-LICENSE.txt" "$BuildDir/assets/"
$oldMenu = Join-Path $BuildDir 'assets/hnr-hbmenu.nro'
if (Test-Path -LiteralPath $oldMenu) { Remove-Item -LiteralPath $oldMenu }

& "$bin/clang.exe" --target=aarch64-linux-android26 -O2 -ffreestanding -fno-stack-protector -ffunction-sections -fdata-sections -c "$root/samples/pocket-maze/maze.c" -o "$BuildDir/pocket-maze.o"
if ($LASTEXITCODE) { throw 'Maze compile failed' }
& "$bin/ld.lld.exe" -static --gc-sections --no-undefined -T "$root/samples/display-journal/image.ld" --oformat=binary "$BuildDir/pocket-maze.o" "$BuildDir/journal-memory.o" -o "$BuildDir/assets/pocket-maze.nro"
if ($LASTEXITCODE) { throw 'Maze link failed' }

# Locally rebuilt, unsigned homebrew package. See android/tests/package_games.py.
$checksums=@{
    'Orbit Pong.xci'='223d9380b7a7ee519bfb1da58cce039cd1d542e0fdb3fb172897fdc8091a583a'
    '2048.nsp'='8a9a5adc2194d8018cfd3fbff7ee2bf71d3ed73694c6ba92ad28852d96a337c7'
    '2048.jpg'='8911b2abf93f7929199b16d5f0e6fcbf43b012e61f1355a69c041dd4c7bba3df'
    '2048-LICENSE.txt'='0be31ab7d370ec84e0228ea77bc8222764e2ae7ce3d7dc4b5c2ee66411b089d8'
}
foreach($file in $checksums.Keys) {
    if ((Get-FileHash -LiteralPath "$root/work/020/$file").Hash -ne $checksums[$file]) {
        throw "Unexpected $file. Rebuild the local homebrew test package per android/tests/package_games.py"
    }
    Copy-Item -LiteralPath "$root/work/020/$file" -Destination "$BuildDir/assets/"
}
