param([Parameter(Mandatory)][string]$Adb,[string]$Serial='emulator-5676',
      [int]$Port=15039,[string]$Evidence,[switch]$ThirdParty)
$ErrorActionPreference='Stop'
if ($Serial -notmatch '^emulator-[0-9]+$') { throw 'This smoke test runs on an Android emulator' }
function Device([string[]]$arguments) {
    & $Adb -P $Port -s $Serial @arguments
    if ($LASTEXITCODE) { throw "ADB failed for $($arguments[0])" }
}
$remote='/data/local/tmp/hnr-menu-roundtrip.xml'
function Tree {
    Device @('shell','uiautomator','dump',$remote) | Out-Null
    [xml]((Device @('shell','cat',$remote)) -join '')
}
function WaitNode([string]$xpath) {
    for ($i=0;$i -lt 8;$i++) {
        $tree=Tree
        $node=$tree.SelectSingleNode($xpath)
        if ($node) { return $node }
    }
    throw "Missing $xpath. Visible: $(($tree.SelectNodes('//node[@text!="" or @content-desc!=""]') | ForEach-Object { $_.text + $_.'content-desc' }) -join ' | ')"
}
function Key([int]$key) { Device @('shell','input','gamepad','keyevent',"$key") | Out-Null }
function Tap([string]$xpath) {
    $node=WaitNode $xpath
    if ($node.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') { throw 'Invalid bounds' }
    $x=([int]$Matches[1]+[int]$Matches[3]) -shr 1
    $y=([int]$Matches[2]+[int]$Matches[4]) -shr 1
    Device @('shell','input','tap',"$x","$y") | Out-Null
}
$library="//*[starts-with(@content-desc,'hbmenu 程序库 · ')]"
function Focus { (WaitNode $library).'content-desc' }
function SelectProgram([string]$name) {
    foreach($key in @(21,22)) {
        for ($j=0;$j -lt 12;$j++) {
            $before=Focus
            if ($before -eq "hbmenu 程序库 · $name") { return }
            Key $key
            Start-Sleep -Milliseconds 400
            if ((Focus) -eq $before) { break }
        }
    }
    throw "Program unavailable: $name"
}
function Capture([string]$name) {
    if (!$Evidence) { return }
    $null=New-Item -ItemType Directory -Force -Path $Evidence
    Device @('shell','screencap','-p','/data/local/tmp/hnr-roundtrip.png') | Out-Null
    Device @('pull','/data/local/tmp/hnr-roundtrip.png',(Join-Path $Evidence "$name.png")) | Out-Null
}
$surface="//*[@content-desc='客体程序画面']"
function LaunchMaze {
    SelectProgram '口袋迷宫'
    Key 96
    $null=WaitNode $surface
}
function CheckReturn([string]$message,[string]$program) {
    $result=WaitNode "//*[contains(@text,'$message')]"
    if ((Focus) -ne "hbmenu 程序库 · $program") { throw 'Focus changed on return' }
    $result.text
}
Device @('shell','am','force-stop','org.hnr.experimental') | Out-Null
Device @('shell','am','start','-W','-n','org.hnr.experimental/.MainActivity') | Out-Null
if ($ThirdParty) {
    $null=WaitNode "//*[@content-desc='Homebrew Menu']"
    Capture '00-home'
}
Tap "//*[@content-desc='Homebrew Menu']"
if ($ThirdParty) {
    SelectProgram 'EdiZon SE'
    Capture '01-original-menu'
    Tap "//*[@text='启动']"
    $null=WaitNode $surface
    Start-Sleep -Seconds 2
    Capture '02-edizon'
    function GuestTap([string]$caption,[string]$name) {
        Tap "//*[@text='$caption']"
        Start-Sleep -Milliseconds 1900
        if ($name) { Capture $name }
    }
    GuestTap 'L' '03-configuration'
    GuestTap 'X' '04-option'
    GuestTap 'R' '05-directory'
    GuestTap 'A' ''
    CheckReturn 'EdiZon SE 已退出' 'EdiZon SE'
    Capture '06-return'
    Key 96
    $null=WaitNode $surface
    Start-Sleep -Seconds 2
    Key 102
    Start-Sleep -Seconds 2
    Capture '07-restored'
    Key 108
    Start-Sleep -Seconds 3
    Capture '08-about'
    Key 97
    Start-Sleep -Seconds 2
    Capture '09-back'
    Key 97
    CheckReturn 'EdiZon SE 已退出' 'EdiZon SE'
    Capture '10-library'
    Tap "//*[@text='桌面']"
    $null=WaitNode "//*[@content-desc='Homebrew Menu']"
    'PASS desktop, hbl.nsp, original hbmenu, EdiZon SE, touch L X R A, relaunch, About, gamepad B, library and desktop'
    return
}
SelectProgram '口袋迷宫'
Capture '01-library'
LaunchMaze
Capture '02-maze-start'
Start-Sleep -Seconds 5
Tap "//*[@text='▼']"
Start-Sleep -Milliseconds 300
Capture '03-maze-moved'
# The first down was touch. Cross the four alternating walls using the D-pad.
foreach ($key in @(20,20,22,22,19,19,22,22,20,20,22,22,19,19,22,22,20,20,20)) { Key $key }
CheckReturn '迷宫通关' '口袋迷宫'
Capture '04-library-return'
LaunchMaze
Tap "//*[@text='B']"
CheckReturn '已退出迷宫' '口袋迷宫'
LaunchMaze
Key 4
CheckReturn '程序已停止' '口袋迷宫'
SelectProgram '显示与存档手记'
$counts=@()
foreach ($i in @(1,2)) {
    Tap "//*[@text='启动']"
    # Wait for the new invocation even when the previous result was already visible.
    Start-Sleep -Milliseconds 700
    $line=CheckReturn 'Display 192x108 / visit' '显示与存档手记'
    if ($line -notmatch '/ visit (\d+).*arm64-compat:0') { throw "Unexpected journal result: $line" }
    $counts += [int]$Matches[1]
    $line
}
if ($counts[1] -ne $counts[0]+1) { throw 'Visit counter did not persist' }
Device @('shell','am','force-stop','org.hnr.experimental') | Out-Null
Device @('shell','am','start','-W','-n','org.hnr.experimental/.MainActivity') | Out-Null
Tap "//*[@content-desc='Homebrew Menu']"
if ((Focus) -ne 'hbmenu 程序库 · 显示与存档手记') { throw 'Focus lost on application restart' }
'PASS hbmenu touch, D-pad, idle guest resume, maze completion, guest exit, Android back, save and focus restoration'
