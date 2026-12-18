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
if (!(Test-Path "E:\androi\platforms\android-34\android.jar")) {
    throw "Android SDK 34 missing in E:\androi"
}

Push-Location "$PSScriptRoot\.."
$oldJava = $env:JAVA_HOME
try {
    $env:JAVA_HOME = $jdk
    $sdk = 'sdk.dir=E:/androi'
    $properties = "local.properties"
    $lines = @(if (Test-Path $properties) { Get-Content $properties -Encoding UTF8 })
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
