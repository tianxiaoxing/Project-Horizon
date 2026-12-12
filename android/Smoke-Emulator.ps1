param([switch]$RuntimeOnly, [switch]$Full, [switch]$CompatibilityProbe, [switch]$CompatibilityApk)
$ErrorActionPreference = 'Stop'
$hnrRoot = Split-Path $PSScriptRoot -Parent
Push-Location $hnrRoot
$env:ANDROID_HOME = Join-Path $hnrRoot 'work/android-tools'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_USER_HOME = (New-Item -ItemType Directory -Force 'work/hnr-emulator').FullName
$env:ANDROID_AVD_HOME = (New-Item -ItemType Directory -Force 'work/hnr-emulator/avd').FullName
$env:ANDROID_ADB_SERVER_PORT = '15039'
$env:ADB_SERVER_SOCKET = 'tcp:127.0.0.1:15039'
$env:TEMP = $env:TMP = (New-Item -ItemType Directory -Force 'work/hnr-emulator/tmp').FullName
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$emulator = Join-Path $env:ANDROID_HOME 'emulator/emulator.exe'
$avdData = (New-Item -ItemType Directory -Force "$env:ANDROID_AVD_HOME/HnrApi35.avd").FullName
@"
avd.ini.encoding=UTF-8
path=$avdData
target=android-35
"@ | Set-Content -LiteralPath "$env:ANDROID_AVD_HOME/HnrApi35.ini" -Encoding ascii
@"
AvdId=HnrApi35
abi.type=x86_64
avd.ini.encoding=UTF-8
disk.dataPartition.size=4G
hw.cpu.arch=x86_64
hw.cpu.ncore=4
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader
hw.keyboard=yes
hw.lcd.density=240
hw.lcd.height=1600
hw.lcd.width=1000
hw.ramSize=2048
image.sysdir.1=system-images/android-35/default/x86_64/
tag.id=default
"@ | Set-Content -LiteralPath "$avdData/config.ini" -Encoding ascii
$hnrConsole = 5676
$serial = "emulator-$hnrConsole"
$ports = @(Get-NetTCPConnection -State Listen -LocalPort $hnrConsole,5677,15039 -ErrorAction SilentlyContinue)
if ($ports.Count) { throw 'HNR emulator/ADB port is already in use' }
function RunAdb([string[]]$arguments) {
    & $adb -P 15039 -s $serial @arguments
    if ($LASTEXITCODE -ne 0) { throw "HNR simulator ADB exited $LASTEXITCODE" }
}
& $adb -P 15039 start-server
if ($LASTEXITCODE) { throw 'Could not start HNR ADB server' }
try {
    $emuProcess = Start-Process -FilePath $emulator -ArgumentList @('-avd','HnrApi35','-port',"$hnrConsole",'-no-window','-no-snapshot','-no-audio','-no-boot-anim','-gpu','swiftshader') -WindowStyle Hidden -PassThru -RedirectStandardOutput 'work/hnr-emulator/stdout.txt' -RedirectStandardError 'work/hnr-emulator/stderr.txt'
    $ready = $false
    for ($attempt=0; $attempt -lt 90; $attempt++) {
        if ((& $adb -P 15039 -s $serial shell getprop sys.boot_completed 2>$null) -eq '1') {
            $ready = $true
            break
        }
        if ($emuProcess.HasExited) { throw "HNR emulator exited $($emuProcess.ExitCode)" }
        Start-Sleep -Seconds 2
    }
    if (!$ready) { throw 'HNR emulator failed to boot within 180s' }
    RunAdb @('shell','getprop','ro.product.cpu.abi')
    RunAdb @('shell','input','keyevent','KEYCODE_WAKEUP')
    RunAdb @('shell','wm','dismiss-keyguard')
    $apk = if ($CompatibilityApk) { 'hnr-android-homebrew-compat.apk' } else { 'hnr-android-homebrew-foundation.apk' }
    RunAdb @('install','-r',"$hnrRoot/outputs/$apk")
    if ($CompatibilityProbe) {
        $probeDir = "$hnrRoot/work/homebrew-upstream"
        $remote = "/data/local/tmp/hnr-probe-$([guid]::NewGuid().ToString('N'))"
        RunAdb @('shell','mkdir',$remote) | Out-Null
        try {
            RunAdb @('push',"$probeDir/engine-x86_64/hnr-compat-probe","$remote/probe")
            RunAdb @('push',"$probeDir/engine-x86_64/libunicorn.so","$remote/libunicorn.so")
            RunAdb @('push',"$hnrRoot/work/android-build/assets/native-storage.nro","$remote/storage.nro")
            RunAdb @('push',"$probeDir/upstream-hbmenu/hbmenu.nro","$remote/hbmenu.nro")
            RunAdb @('shell','chmod','700',"$remote/probe")
            $control = @(RunAdb @('shell',"LD_LIBRARY_PATH=$remote","$remote/probe","$remote/storage.nro"))
            $control
            if (($control -join [char]10) -notmatch 'Compatibility exit 42: HNR save committed') {
                throw 'Compatibility engine failed the working NRO control'
            }
            $upstream = & $adb -P 15039 -s $serial shell "LD_LIBRARY_PATH=$remote" "$remote/probe" "$remote/hbmenu.nro"
            $status = $LASTEXITCODE
            $upstream
            if ($status -notin 0,10 -or ($upstream -join [char]10) -notmatch 'Compatibility (exit|stopped)') {
                throw 'Upstream probe did not report a guest result'
            }
        } finally {
            RunAdb @('shell','rm','-f',"$remote/probe","$remote/libunicorn.so","$remote/storage.nro","$remote/hbmenu.nro") | Out-Null
            RunAdb @('shell','rmdir',$remote) | Out-Null
        }
    }
    if ($RuntimeOnly -or $Full) {
        $buildName = if ($CompatibilityApk) { 'android-compat-build' } else { 'android-build' }
        RunAdb @('install','-r',"$hnrRoot/work/$buildName/instrumentation/hnr-smoke.apk")
        $integration = @(RunAdb @('shell','am','instrument','-w','-r','org.hnr.experimental.smoke/org.hnr.experimental.NativeIntegration'))
        $integration | Where-Object { $_ -notmatch '^INSTRUMENTATION_RESULT: frame_png=' }
        $text = $integration -join "`n"
        if ($text -notmatch 'PASS native-exit\.nro: Horizon SVC reached HNR / cpp-interpreter:42' -or
            $text -notmatch 'PASS native-ipc\.nro: en-US / cpp-interpreter:42' -or
            $text -notmatch 'PASS native-tls\.nro: en-US / cpp-interpreter:42' -or
            $text -notmatch 'PASS native-loader\.nro: NRO loader and heap ready / cpp-interpreter:42' -or
            $text -notmatch 'PASS imported native-loader\.nro: reopened exact image / cpp-interpreter:42' -or
            $text -notmatch 'PASS native-boot\.nro: HNR Homebrew loader / cpp-interpreter:42' -or
            $text -notmatch 'PASS imported native-boot\.nro: reopened exact image / cpp-interpreter:42' -or
            $text -notmatch 'PASS native-graphics\.nro: (Vulkan|Software) 96x54 bitmap and input-dependent pixels' -or
            $text -notmatch 'PASS native-media\.nro: 8 live frames, 25600 PCM samples and cooperative stop' -or
            $text -notmatch 'PASS native-audout\.nro: 48 kHz stereo PCM via bundled and imported runs / AudioTrack queued stereo' -or
            $text -notmatch 'PASS native-audout-auto\.nro: 48 kHz stereo PCM via bundled and imported runs / AudioTrack played 2400 frames before event' -or
            $text -notmatch 'PASS native-storage\.nro: committed, reloaded, isolated by digest and refused damaged state' -or
            $text -notmatch 'INSTRUMENTATION_CODE: -1') { throw 'Android JNI integration verification failed' }
        if ($CompatibilityApk -and !$text.Contains('PASS display-journal.nro: libnx CMIF, Default 192x108, committed visits 1 and 2')) {
            throw 'Display Journal failed its two-run save check'
        }
        if ($CompatibilityApk -and !$text.Contains('PASS original hbmenu 3.6.1: 1280x720, Npad Right and A, NextLoadPath sdmc:/switch/PocketMaze.nro')) {
            throw 'The unchanged upstream NRO did not reach the APK compatibility backend'
        }
        $png = [regex]::Match($text,'(?m)^INSTRUMENTATION_RESULT: frame_png=([a-zA-Z0-9+/=]+)\s*$')
        if (!$png.Success) { throw 'Rendered Android frame missing from integration output' }
        [IO.File]::WriteAllBytes("$hnrRoot/outputs/hnr-vulkan-frame.png",[Convert]::FromBase64String($png.Groups[1].Value))
        if (!$Full) { return }
    }
    RunAdb @('shell','am','start','-W','-n','org.hnr.experimental/.MainActivity')
    if ($CompatibilityApk) {
        & "$PSScriptRoot/tests/HbMenu-RoundTrip.ps1" -Adb $adb -Serial $serial -Evidence "$hnrRoot/work/hbmenu-smoke"
        return
    }
    function SnapshotHnr {
        $remote = "/data/local/tmp/hnr-smoke-$([guid]::NewGuid().ToString('N')).xml"
        try {
            for ($attempt=0; $attempt -lt 6; $attempt++) {
                $dump = (RunAdb @('shell','uiautomator','dump',$remote) 2>&1) -join "`n"
                if ($dump.Contains('UI hierchary dumped') -or $dump.Contains('UI hierarchy dumped')) {
                    $snapshot = [xml]((RunAdb @('shell','cat',$remote)) -join "`n")
                    if ($snapshot.SelectSingleNode("//node[@package='org.hnr.experimental']")) { return $snapshot }
                }
                Start-Sleep -Seconds 2
            }
            throw 'HNR emulator window did not become ready'
        } finally { RunAdb @('shell','rm','-f',$remote) | Out-Null }
    }
    function WaitHnrNode([string]$xpath) {
        for ($attempt=0; $attempt -lt 4; $attempt++) {
            $ui = SnapshotHnr
            $node = $ui.SelectSingleNode($xpath)
            if ($node) { return $node }
        }
        $visible = $ui.SelectNodes("//node[@package='org.hnr.experimental' and @text!='']") |
            ForEach-Object { $_.text }
        throw "HNR UI condition unavailable. Visible text: $($visible -join ' | ')"
    }
    function TapHnr([string]$xpath) {
        $button = WaitHnrNode $xpath
        if ($button.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') { throw 'Invalid control bounds' }
        RunAdb @('shell','input','tap',"$(([int]$Matches[1]+[int]$Matches[3])/2 -as [int])","$(([int]$Matches[2]+[int]$Matches[4])/2 -as [int])")
    }
    $null = WaitHnrNode "//*[contains(@text,'JNI 运行核心可用')]"
    TapHnr "//*[@enabled='true' and (@text='运行 JNI HOMEBREW 样本' or @text='运行 JNI Homebrew 样本')]"
    $exit = WaitHnrNode "//*[contains(@text,'客体调试输出') and contains(@text,'Horizon SVC reached HNR') and contains(@text,'退出结果 cpp-interpreter:42')]"
    $exit.text
    TapHnr "//*[@enabled='true' and @text='运行 IPC 样本']"
    $ipc = WaitHnrNode "//*[contains(@text,'客体调试输出') and contains(@text,'en-US') and contains(@text,'退出结果 cpp-interpreter:42')]"
    $ipc.text
    TapHnr "//*[@enabled='true' and @text='运行标准音频样本']"
    $audout = WaitHnrNode "//*[contains(@text,'HNR audout AutoSelect played') and contains(@text,'4800 个采样') and contains(@text,'退出结果 cpp-interpreter:42')]"
    $audout.text
    TapHnr "//*[@enabled='true' and @text='运行私有存档样本']"
    $storage = WaitHnrNode "//*[contains(@text,'HNR save ') and contains(@text,'退出结果 cpp-interpreter:42')]"
    $storage.text
    TapHnr "//*[@enabled='true' and @text='运行私有存档样本']"
    $storage = WaitHnrNode "//*[contains(@text,'HNR save restored') and contains(@text,'退出结果 cpp-interpreter:42')]"
    $storage.text
    TapHnr "//*[@enabled='true' and @text='运行图形样本']"
    $graphics = WaitHnrNode "//*[contains(@text,'HNR graphics submitted') and contains(@text,'退出结果 cpp-interpreter:42')]"
    $graphics.text
    $layers = RunAdb @('shell','dumpsys','SurfaceFlinger','--list')
    if (($layers -join [char]10) -notmatch 'SurfaceView.*org\.hnr\.experimental') {
        throw 'HNR did not create its guest SurfaceView layer'
    }
    'PASS: guest SurfaceView layer active.'
} finally {
    if ($emuProcess) {
        & $adb -P 15039 -s $serial emu kill 2>$null
        if (!$emuProcess.WaitForExit(10000)) { Stop-Process -Id $emuProcess.Id -ErrorAction SilentlyContinue }
    }
    & $adb -P 15039 kill-server
}
Pop-Location
