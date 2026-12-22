param(
    [ValidateSet("test", "assembleDebug", "assembleRelease")]
    [string]$Task = "assembleDebug"
)
$ErrorActionPreference = "Stop"
$jdk = @($env:JAVA_HOME, "D:\Pycharm\PyCharm 2025.2.4\jbr") | Where-Object {
    $_ -and (Test-Path "$_\bin\javac.exe") -and
        (Select-String -Quiet -Path "$_\release" -Pattern '^JAVA_VERSION="(17|21)[."]')
} | Select-Object -First 1
if (!$jdk) { throw "Set JAVA_HOME to a JDK 17 or 21 installation." }

Push-Location "$PSScriptRoot\.."
$oldJava = $env:JAVA_HOME
try {
    $env:JAVA_HOME = $jdk
    $properties = "local.properties"
    $lines = @(if (Test-Path $properties) { Get-Content $properties -Encoding UTF8 })
    $existingSdk = ($lines | Where-Object { $_ -match '^\s*sdk\.dir\s*[:=]' } | Select-Object -First 1)
    if ($existingSdk) {
        $existingSdk = ($existingSdk -replace '^\s*sdk\.dir\s*[:=]\s*', '').Replace('\:', ':').Replace('\\', '\')
    }
    $sdkDir = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, $existingSdk, "E:\androi") | Where-Object {
        $_ -and (Test-Path "$_\platforms\android-34\android.jar")
    } | Select-Object -First 1
    if (!$sdkDir) {
        throw "Android SDK 34 not found. Set ANDROID_HOME or configure sdk.dir in local.properties."
    }
    $sdk = 'sdk.dir=' + ($sdkDir.Replace('\', '/'))
    if (@($lines -match '^\s*sdk\.dir\s*[:=]').Count -ne 1 -or $lines -cnotcontains $sdk) {
        $lines = @($lines -notmatch '^\s*sdk\.dir\s*[:=]') + $sdk
        [IO.File]::WriteAllLines("$PWD\$properties", $lines, [Text.UTF8Encoding]::new($false))
    }
    & .\gradlew.bat $Task
    if ($LASTEXITCODE -ne 0) { throw "Gradle $Task failed ($LASTEXITCODE)" }
} finally {
    $env:JAVA_HOME = $oldJava
    Pop-Location
}
