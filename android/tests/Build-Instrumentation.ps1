param([switch]$CompatibilityApk)
$ErrorActionPreference = 'Stop'
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$buildName = if ($CompatibilityApk) { 'android-compat-build' } else { 'android-build' }
$build = Join-Path $root "work/$buildName"
$tools = Join-Path $root 'work/android-tools'
$javaBin = Join-Path $tools 'jdk/jdk-17.0.20.1+1/bin'
$androidJar = Join-Path $tools 'platforms/android-36/android.jar'
$bt = Join-Path $tools 'build-tools/android-16'
$work = (New-Item -ItemType Directory -Force (Join-Path $build 'instrumentation')).FullName
$classes = (New-Item -ItemType Directory -Force "$work/classes").FullName
$targetClasses = Join-Path $build 'classes.jar'
$key = Join-Path $root 'work/android-build/hnr-debug.p12'
$env:TEMP = $env:TMP = (New-Item -ItemType Directory -Force "$work/tmp").FullName
foreach ($file in @($targetClasses,$key)) { if (!(Test-Path -LiteralPath $file)) { throw 'Build HNR before compiling its emulator runner' } }

function Run($cmd, [string[]]$arguments) {
    & $cmd @arguments
    if ($LASTEXITCODE) { throw "$cmd exited $LASTEXITCODE" }
}

@"
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="org.hnr.experimental.smoke">
    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36" />
    <application android:debuggable="true" android:label="HNR Emulator Smoke" />
    <instrumentation android:name="org.hnr.experimental.NativeIntegration" android:targetPackage="org.hnr.experimental" />
    <instrumentation android:name="org.hnr.experimental.NszCheck" android:targetPackage="org.hnr.experimental" />
    <instrumentation android:name="org.hnr.experimental.NetDriveCheck" android:targetPackage="org.hnr.experimental" />
    <instrumentation android:name="org.hnr.experimental.DriveResumeCheck" android:targetPackage="org.hnr.experimental" />
    <instrumentation android:name="org.hnr.experimental.PlayersCheck" android:targetPackage="org.hnr.experimental" />
    <instrumentation android:name="org.hnr.experimental.ReportCheck" android:targetPackage="org.hnr.experimental" />
    <instrumentation android:name="org.hnr.experimental.VirtualPadCheck" android:targetPackage="org.hnr.experimental" />
</manifest>
"@ | Set-Content -LiteralPath "$work/AndroidManifest.xml" -Encoding utf8

Run "$javaBin/javac.exe" @('-encoding','UTF-8','--release','11','-classpath',"$androidJar;$targetClasses",
    '-d',$classes,"$PSScriptRoot/NativeIntegration.java","$PSScriptRoot/NszCheck.java","$PSScriptRoot/NetDriveCheck.java","$PSScriptRoot/DriveResumeCheck.java","$PSScriptRoot/PlayersCheck.java","$PSScriptRoot/VirtualPadCheck.java","$PSScriptRoot/ReportCheck.java")
Run "$javaBin/jar.exe" @('--create','--file',"$work/classes.jar",'-C',$classes,'.')
Run "$javaBin/java.exe" @('-cp',"$bt/lib/d8.jar",'com.android.tools.r8.D8','--min-api','26','--lib',$androidJar,
    '--classpath',$targetClasses,'--output',$work,"$work/classes.jar")
$link = @('link','-o',"$work/unsigned.apk",'-I',$androidJar,'--manifest',"$work/AndroidManifest.xml")
if ($CompatibilityApk) {
    $assets = (New-Item -ItemType Directory -Force "$work/assets").FullName
    $hbmenu = Join-Path $root 'work/homebrew-upstream/upstream-hbmenu/hbmenu.nro'
    if ((Get-FileHash -LiteralPath $hbmenu).Hash -ne '6CF6D130515723EBE0041C2479420CAF9726895087439FF7B2E528C2ED39C100') {
        throw 'Upstream fixture checksum mismatch'
    }
    Copy-Item -LiteralPath $hbmenu -Destination "$assets/hbmenu.nro"
    Copy-Item -LiteralPath "$root/work/020/2048.xci" -Destination "$assets/2048.xci"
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
        Copy-Item -LiteralPath "$root/work/020/$file" -Destination "$assets/"
    }
    $link += @('-A',$assets)
}
Run "$bt/aapt2.exe" $link
Push-Location $work
try { Run "$javaBin/jar.exe" @('--update','--file','unsigned.apk','classes.dex') }
finally { Pop-Location }
Run "$bt/zipalign.exe" @('-f','4',"$work/unsigned.apk","$work/aligned.apk")
Run "$javaBin/java.exe" @('-jar',"$bt/lib/apksigner.jar",'sign','--ks',$key,'--ks-pass','pass:android',
    '--key-pass','pass:android','--out',"$work/hnr-smoke.apk","$work/aligned.apk")
