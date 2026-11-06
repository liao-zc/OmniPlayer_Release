param([string]$Hash = '2BBBEE8956892338B47F0284F0C16D0C513092A5')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root
$devices = (& adb devices) -join "`n"
if ($devices -notmatch '(?m)^emulator-\d+\s+device') { throw 'Start an Android emulator before running the real magnet acceptance test.' }
$gradle = (Get-Command gradle -ErrorAction Stop).Source
$testClass = 'com.omniplayer.UserMagnetAcceptanceTest#suppliedMagnetResolvesAndRendersVideo'
& $gradle --no-daemon ':app:connectedDebugAndroidTest' `
  "-Pandroid.testInstrumentationRunnerArguments.class=$testClass" `
  "-Pandroid.testInstrumentationRunnerArguments.realMagnetAcceptance=true" `
  "-Pandroid.testInstrumentationRunnerArguments.hash=$Hash"
if ($LASTEXITCODE -ne 0) {
    throw "Real BTIH playback acceptance failed. Inspect files/manual-shots/torrent-check.json on the emulator; a pass requires video dimensions, a first frame, and 15 seconds of playback progress."
}
Write-Host "Real BTIH playback acceptance passed for $Hash."
