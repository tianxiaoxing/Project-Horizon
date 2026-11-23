param([switch]$Offline)
$ErrorActionPreference = 'Stop'
$hnrRoot = Split-Path $PSScriptRoot -Parent
Push-Location $hnrRoot
try {
    $env:ANDROID_HOME = (Resolve-Path 'work/android-tools').Path
    $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
    $env:ANDROID_USER_HOME = (New-Item -ItemType Directory -Force 'work/gradle-android-user').FullName
    $env:GRADLE_USER_HOME = (New-Item -ItemType Directory -Force 'work/gradle-user').FullName
    $env:TEMP = $env:TMP = (New-Item -ItemType Directory -Force 'work/gradle-tmp').FullName
    $env:JAVA_HOME = (Resolve-Path 'work/android-tools/jdk/jdk-17.0.20.1+1').Path
    $env:PATH = "$env:JAVA_HOME/bin;$env:PATH"
    $toolDir = (Resolve-Path 'work/native-toolchain').Path
    $ndk = (Resolve-Path "$toolDir/android-ndk-r28c").Path
    $cmake = (Resolve-Path "$toolDir/cmake-3.22.1").Path
    $bt = (Resolve-Path "$env:ANDROID_HOME/build-tools/android-16").Path
    foreach ($descriptor in @(@('ndk/28.2.13676358',$ndk), @('cmake/3.22.1',$cmake), @('build-tools/36.0.0',$bt))) {
        $path = Join-Path $env:ANDROID_HOME $descriptor[0]
        if (!(Test-Path -LiteralPath $path)) {
            New-Item -ItemType Directory -Force -Path (Split-Path $path -Parent) | Out-Null
            New-Item -ItemType Junction -Path $path -Target $descriptor[1] | Out-Null
        }
    }
    $local = 'android/local.properties'
    if (!(Test-Path -LiteralPath $local)) {
        "sdk.dir=$($env:ANDROID_HOME.Replace('\','/'))" | Set-Content -LiteralPath $local -Encoding ascii
    }
    & pwsh -NoProfile -File "$PSScriptRoot/Build.ps1" -AssetsOnly
    if ($LASTEXITCODE) { throw "HNR asset generation failed" }
    $hnrGradle = Join-Path $toolDir 'gradle-8.13/bin/gradle.bat'
    $gradleArguments = @('-p','android','--no-daemon','--console=plain')
    if ($Offline) { $gradleArguments += '--offline' }
    $gradleArguments += 'assembleDebug'
    & $hnrGradle @gradleArguments *>&1 | Tee-Object -FilePath outputs/android-gradle-build.txt
    if ($LASTEXITCODE) { throw "Gradle exited $LASTEXITCODE" }
} finally { Pop-Location }
