param([switch]$AssetsOnly, [switch]$Compatibility)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$toolsDir = Join-Path $root 'work/android-tools'
$buildName = if ($Compatibility) { 'android-compat-build' } else { 'android-build' }
$build = (New-Item -ItemType Directory -Force (Join-Path $root "work/$buildName")).FullName
$output = Join-Path $root $(if ($Compatibility) { 'outputs/hnr-android-0.40-test.apk' } else { 'outputs/hnr-android-homebrew-foundation.apk' })
$lock = Get-Content (Join-Path $PSScriptRoot 'toolchain.lock.json') -Raw | ConvertFrom-Json
foreach ($entry in @(@('jdk.zip', $lock.jdk.sha256), @('platform-36_r02.zip', $lock.platform.sha256), @('build-tools_r36_windows.zip', $lock.buildTools.sha256))) {
    if ((Get-FileHash (Join-Path $toolsDir $entry[0]) -Algorithm SHA256).Hash -ne $entry[1]) {
        throw "Tool archive hash mismatch for $($entry[0])"
    }
}
$jdk = @(Get-ChildItem "$toolsDir/jdk" -Directory -Filter 'jdk-17.0.20.1+1')
$platform = @(Get-ChildItem "$toolsDir/platforms" -Filter android.jar -Recurse)
$aapt = @(Get-ChildItem "$toolsDir/build-tools" -Filter aapt2.exe -Recurse)
if ($jdk.Count -ne 1 -or $platform.Count -ne 1 -or $aapt.Count -ne 1) { throw 'Pinned Android tools absent or ambiguous' }
$env:JAVA_HOME = $jdk[0].FullName
$env:PATH = "$env:JAVA_HOME/bin;$env:PATH"
$env:ANDROID_USER_HOME = (New-Item -ItemType Directory -Force "$build/android-user").FullName
$env:GRADLE_USER_HOME = (New-Item -ItemType Directory -Force "$build/gradle-user").FullName
$env:TEMP = $env:TMP = (New-Item -ItemType Directory -Force "$build/tmp").FullName
$classes = (New-Item -ItemType Directory -Force "$build/classes").FullName
$assets = (New-Item -ItemType Directory -Force "$build/assets").FullName
$bt = $aapt[0].Directory.FullName
$jar = $platform[0].FullName
function Run($cmd, [string[]]$arguments) {
    & $cmd @arguments
    if ($LASTEXITCODE -ne 0) { throw "$cmd exited $LASTEXITCODE" }
}
Add-Type -Path (Join-Path $root 'src/Core.cs')
[IO.File]::WriteAllBytes("$assets/exit42.nro", [Hnr.Fixture]::Make(42))
[IO.File]::WriteAllBytes("$assets/exit7.nro", [Hnr.Fixture]::Make(7))
$java = Join-Path $env:JAVA_HOME 'bin/java.exe'
$javac = Join-Path $env:JAVA_HOME 'bin/javac.exe'
$source = Join-Path $PSScriptRoot 'src/org/hnr/experimental'
$testClasses = (New-Item -ItemType Directory -Force "$build/test-classes").FullName
Run $javac @('-version')
Run $javac @('-encoding','UTF-8','--release','11','-d',$testClasses,"$source/RuntimeCore.java","$PSScriptRoot/tests/CoreTest.java","$PSScriptRoot/tests/SaveFixture.java","$PSScriptRoot/tests/MemoryTest.java","$PSScriptRoot/tests/FrameFixture.java","$source/FramePacing.java","$PSScriptRoot/tests/FramePacingTest.java")
Run $java @('-cp',$testClasses,'org.hnr.experimental.FramePacingTest')
Run $java @('-cp',$testClasses,'org.hnr.experimental.SaveFixture',"$assets/exit42.nro","$assets/save42.nro","$assets/save7.nro")
Run $java @('-cp',$testClasses,'org.hnr.experimental.FrameFixture',"$assets/exit42.nro","$assets/horizon-frame.nro")
Run $java @('-cp',$testClasses,'org.hnr.experimental.CoreTest',"$assets/exit42.nro","$assets/exit7.nro")
Run $java @('-cp',$testClasses,'org.hnr.experimental.MemoryTest',"$assets/exit42.nro","$assets/save42.nro","$assets/save7.nro")
if ($Compatibility) {
    Run $javac @('-encoding','UTF-8','--release','11','-d',$testClasses,"$source/RetailKeys.java","$source/RetailFirmware.java","$PSScriptRoot/tests/RetailKeysCheck.java","$PSScriptRoot/tests/RetailFirmwareCheck.java")
    Run $java @('-cp',$testClasses,'org.hnr.experimental.RetailKeysCheck')
    Run $java @('-cp',$testClasses,'org.hnr.experimental.RetailFirmwareCheck')
    & "$PSScriptRoot/Build-Retail.ps1" -BuildDir $build
}
& (Join-Path $PSScriptRoot 'Build-Native.ps1') -BuildDir $build -Compatibility:$Compatibility
if ($Compatibility) {
    Copy-Item -LiteralPath "$root/work/native-toolchain/kotlinc/license/LICENSE.txt" -Destination "$assets/kotlin-LICENSE.txt"
    Copy-Item -LiteralPath "$root/work/native-toolchain/kotlinc/license/NOTICE.txt" -Destination "$assets/kotlin-NOTICE.txt"
    Copy-Item -LiteralPath "$root/work/native-toolchain/android-ndk-r28c/NOTICE" -Destination "$assets/ndk-NOTICE.txt"
    & "$PSScriptRoot/Build-DisplayJournal.ps1" -BuildDir $build
    & "$PSScriptRoot/Build-HbMenu.ps1" -BuildDir $build
    Copy-Item -LiteralPath "$root/work/homebrew-upstream/unicorn-2.1.4/COPYING" -Destination "$assets/unicorn-COPYING.txt"
    Copy-Item -LiteralPath "$PSScriptRoot/COMPAT-NOTICE.txt" -Destination $assets
}
if ($AssetsOnly) { return }
$kotlinDir = Join-Path $root 'work/native-toolchain/kotlinc'
$kotlinArchive = Join-Path $root 'work/native-toolchain/kotlin-official.zip'
$nativeLock = Get-Content (Join-Path $PSScriptRoot 'native/toolchain.lock.json') -Raw | ConvertFrom-Json
if ((Get-FileHash -LiteralPath $kotlinArchive -Algorithm SHA256).Hash -ne $nativeLock.kotlin.sha256) {
    throw 'Kotlin compiler archive checksum mismatch'
}
$stdlib = Join-Path $kotlinDir 'lib/kotlin-stdlib.jar'
Run $javac @('-encoding','UTF-8','--release','11','-classpath',$jar,'-d',$classes,"$source/RuntimeCore.java")
Run $java @('-cp',"$kotlinDir/lib/*",'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
    '-kotlin-home',$kotlinDir,'-jvm-target','11','-classpath',"$classes;$jar",
    '-d',$classes,"$PSScriptRoot/kotlin/org/hnr/experimental/NativeRuntime.kt")
Run $javac @('-encoding','UTF-8','--release','11','-classpath',"$classes;$jar;$stdlib",'-d',$classes,"$source/CatalogProgram.java","$source/MediaPlayback.java","$source/GuestSurface.java","$source/HomeArt.java","$source/Players.java","$source/PlayerPanel.java","$source/LaunchScreen.java","$source/VirtualPad.java","$source/MenuResources.java","$source/GameFolder.java","$source/TitleIcon.java","$source/NvnProgram.java","$source/CloudLibrary.java","$source/DriveDestination.java","$source/NetDrive.java","$source/DriveJob.java","$source/DriveService.java","$source/NetDiskActivity.java","$source/HomeFeedback.java","$source/HorizonHome.java","$source/HorizonPackage.java","$source/PackageCheck.java","$source/LibraryCheck.java","$source/Nsz.java","$source/GameTitle.java","$source/RunReport.java","$source/CoreDiagnosis.java","$source/PhoneRuntime.java","$source/FramePacing.java","$source/GamePrompt.java","$source/FrameSmoother.java","$source/FrameMeter.java","$source/RetailActivity.java","$source/RetailContent.java","$source/RetailKeys.java","$source/RetailFirmware.java","$source/RetailLibrary.java","$source/NsoImage.java","$source/HbMenuView.java","$source/MainActivity.java")
Run $javac @('-encoding','UTF-8','--release','11','-classpath',"$classes;$jar",'-d',$testClasses,"$PSScriptRoot/tests/ReportSizeTest.java")
Run $java @('-cp',"$testClasses;$classes;$jar",'org.hnr.experimental.ReportSizeTest')
Run $javac @('-encoding','UTF-8','--release','11','-classpath',"$classes;$jar",'-d',$testClasses,"$PSScriptRoot/tests/PackageCheckTest.java")
Run $java @('-cp',"$testClasses;$classes;$jar",'org.hnr.experimental.PackageCheckTest')
Run "$env:JAVA_HOME/bin/jar.exe" @('--create','--file',"$build/classes.jar",'-C',$classes,'.')
$phoneJar = @()
if ($Compatibility) {
    $python = if ($env:HNR_PYTHON) { $env:HNR_PYTHON } else { 'python' }
    Run $python @("$PSScriptRoot/phone/build.py",'--apk',$build)
    $phoneJar += "$root/work/035/android-arm64/runtimes/android-arm64/native/libSystem.Security.Cryptography.Native.Android.jar"
}
Run $java (@('-cp',"$bt/lib/d8.jar",'com.android.tools.r8.D8','--min-api','26','--lib',$jar,'--output',$build,"$build/classes.jar",$stdlib)+$phoneJar)
$manifest = [xml](Get-Content (Join-Path $PSScriptRoot 'AndroidManifest.xml') -Raw)
$manifest.DocumentElement.SetAttribute('package', 'org.hnr.experimental')
if ($Compatibility) {
    Run $javac @('-encoding','UTF-8','--release','11','-d',$testClasses,"$PSScriptRoot/DesktopSounds.java")
    # A subsequent stock build must never inherit a local resource set.
    foreach ($item in 'waiticon_00.brti','waiticon_01.brti','IcoBtnPlusRev_24.brti','IcoGameCardIn_64.brti','IcoBattM_64.brti',
            'RdtBtnIconGame_DecideTouch.bflan','RdtBtnIconGame_DecideKey.bflan','RdtBtnSet_DecideTouch.bflan',
            'Waiticon_Wait.bflan','ui-on.wav','ui-off.wav','ui-dialog.wav','ui-settings.wav') {
        if (Test-Path -LiteralPath "$assets/$item") { Remove-Item -LiteralPath "$assets/$item" }
    }
    if ($env:HNR_MENU_SOURCE) {
        $python = if ($env:HNR_PYTHON) { $env:HNR_PYTHON } else { 'python' }
        Run $python @("$PSScriptRoot/MenuAssets.py",$env:HNR_MENU_SOURCE,$assets)
    } else {
        Run $java @('-cp',$testClasses,'DesktopSounds',$assets)
    }
    $androidNs = 'http://schemas.android.com/apk/res/android'
    $vibrate = $manifest.CreateElement('uses-permission')
    [void]$vibrate.SetAttribute('name',$androidNs,'android.permission.VIBRATE')
    [void]$manifest.DocumentElement.InsertBefore($vibrate,$manifest.SelectSingleNode('/manifest/application'))
    # The ARM64 core opens the loopback UDP controller during retro_init,
    # before the offline game setting is applied. Without this it aborts.
    $udp = $manifest.CreateElement('uses-permission')
    [void]$udp.SetAttribute('name', $androidNs, 'android.permission.INTERNET')
    [void]$manifest.DocumentElement.InsertBefore($udp,$manifest.SelectSingleNode('/manifest/application'))
    $manifest.DocumentElement.SetAttribute('versionCode', $androidNs, '42')
    [void]$manifest.SelectSingleNode('/manifest/application').SetAttribute('extractNativeLibs',$androidNs,'true')
    $manifest.DocumentElement.SetAttribute('versionName', $androidNs, '0.40-test')
    [void]$manifest.SelectSingleNode('/manifest/application').SetAttribute('appCategory',$androidNs,'game')
    [void]$manifest.SelectSingleNode('/manifest/application').SetAttribute('icon',$androidNs,'@mipmap/launcher')
    $manifest.SelectSingleNode('/manifest/application/activity').SetAttribute('screenOrientation', $androidNs, 'sensorLandscape')
}
$manifest.Save("$build/AndroidManifest.xml")
if ($Compatibility) {
    foreach ($shader in 'motion.frag','interpolate.frag') {
        Copy-Item -LiteralPath "$PSScriptRoot/native/$shader" -Destination "$assets/$shader"
    }
}
$link = @('link','-0','wav','-0','zip','-o',"$build/unsigned.apk",'-I',$jar,'--manifest',"$build/AndroidManifest.xml",'-A',$assets)
if ($Compatibility) {
    Run "$bt/aapt2.exe" @('compile','--dir',"$PSScriptRoot/res",'-o',"$build/hnr-res.zip")
    $link += "$build/hnr-res.zip"
}
Run "$bt/aapt2.exe" $link
Push-Location $build
try { Run "$env:JAVA_HOME/bin/jar.exe" @('--update','--no-compress','--file','unsigned.apk','classes.dex','lib') }
finally { Pop-Location }
Run "$bt/zipalign.exe" @('-f','-P','16','4',"$build/unsigned.apk","$build/aligned.apk")
$key = "$root/work/android-build/hnr-debug.p12"
New-Item -ItemType Directory -Force (Split-Path $key -Parent) | Out-Null
if (!(Test-Path $key)) {
    if ($Compatibility) { throw 'Restore the original HNR signing key to build an in-place compatibility upgrade.' }
    Run "$env:JAVA_HOME/bin/keytool.exe" @('-genkeypair','-storetype','PKCS12','-keystore',$key,'-storepass','android','-keypass','android','-alias','hnr-local-debug','-dname','CN=HNR Local Debug','-keyalg','RSA','-keysize','2048','-validity','10000')
}
$signer = "$bt/lib/apksigner.jar"
$signed = "$build/signed.apk"
Run $java @('-jar',$signer,'sign','--ks',$key,'--ks-pass','pass:android','--key-pass','pass:android','--out',$signed,"$build/aligned.apk")
Run $java @('-jar',$signer,'verify','--verbose','--print-certs',$signed)
Run "$bt/zipalign.exe" @('-c','-P','16','4',$signed)
Run "$bt/aapt2.exe" @('dump','badging',$signed)
if ($Compatibility) {
    $names = & "$env:JAVA_HOME/bin/jar.exe" --list --file $signed
    foreach ($abi in 'arm64-v8a','x86_64') {
        if ($names -notcontains "assets/phone-$abi.zip" -or $names -notcontains "lib/$abi/libcoreclr.so") {
            throw "Missing Android runtime for $abi"
        }
    }
}
Copy-Item $signed $output -Force
Get-FileHash $output -Algorithm SHA256 | Format-List
