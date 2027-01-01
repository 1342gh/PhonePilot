param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$Tasks = @('assembleRelease')
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path

# Relocated toolchain and external signing material on D:.
$env:JAVA_HOME = 'D:\Java\jdk-17'
$env:PHONEPILOT_SIGN_DIR = 'D:\签名\签名2'
$env:GRADLE_USER_HOME = Join-Path $Root '.gradle-home'

$tmp = Join-Path $Root '.tmp'
New-Item -ItemType Directory -Force -Path $tmp | Out-Null
$env:TEMP = $tmp
$env:TMP = $tmp

$bundledGradle = Join-Path $Root '.tools\gradle-8.7\bin\gradle.bat'
if (Test-Path -LiteralPath $bundledGradle) {
    & $bundledGradle @Tasks --no-daemon
} else {
    & (Join-Path $Root 'gradlew.bat') @Tasks
}
exit $LASTEXITCODE
