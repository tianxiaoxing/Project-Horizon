param([switch]$WithGradle)
$ErrorActionPreference = 'Stop'
$hnrRoot = Split-Path $PSScriptRoot -Parent
$tools = (New-Item -ItemType Directory -Force (Join-Path $hnrRoot 'work/native-toolchain')).FullName
$lock = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'native/toolchain.lock.json') -Raw | ConvertFrom-Json

function Install-HnrTool($locked, $archiveName, $targetFolder, $ready) {
    $archive = Join-Path $tools $archiveName
    $checksum = if ($locked.sha256) { $locked.sha256 } else { $locked.sha1 }
    $hashAlgorithm = if ($locked.sha256) { 'SHA256' } else { 'SHA1' }
    if (!(Test-Path -LiteralPath $archive)) {
        & curl.exe --fail --silent --show-error --location --retry 2 --output "$archive.part" $locked.uri
        if ($LASTEXITCODE) { throw "Could not download $archiveName" }
        if ((Get-FileHash -LiteralPath "$archive.part" -Algorithm $hashAlgorithm).Hash -ne $checksum) {
            throw "$archiveName checksum mismatch"
        }
        Move-Item -LiteralPath "$archive.part" -Destination $archive
    }
    if ((Get-FileHash -LiteralPath $archive -Algorithm $hashAlgorithm).Hash -ne $checksum) {
        throw "$archiveName checksum mismatch"
    }
    if (!(Test-Path -LiteralPath (Join-Path $tools $ready))) {
        $destination = (New-Item -ItemType Directory -Force (Join-Path $tools $targetFolder)).FullName
        & tar.exe -xf $archive -C $destination
        if ($LASTEXITCODE) { throw "Could not extract $archiveName" }
        if (!(Test-Path -LiteralPath (Join-Path $tools $ready))) { throw "Unexpected $archiveName layout" }
    }
}

Install-HnrTool $lock.ndk 'android-ndk-r28c-windows.zip' '.' 'android-ndk-r28c/source.properties'
Install-HnrTool $lock.cmake 'cmake-3.22.1-windows.zip' 'cmake-3.22.1' 'cmake-3.22.1/bin/cmake.exe'
Install-HnrTool $lock.kotlin 'kotlin-official.zip' '.' 'kotlinc/bin/kotlinc.bat'
if ($WithGradle) {
    Install-HnrTool $lock.gradle 'gradle-8.13-bin.zip' '.' 'gradle-8.13/bin/gradle.bat'
}
