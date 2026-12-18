param([string]$Hash = '2BBBEE8956892338B47F0284F0C16D0C513092A5', [switch]$RequireFullPlayback)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root
$devices = (& adb devices) -join "`n"
if ($devices -notmatch '(?m)^emulator-\d+\s+device') { throw 'Start an Android emulator before running the real magnet acceptance test.' }
$gradle = (Get-Command gradle -ErrorAction Stop).Source
$testClass = 'com.omniplayer.UserMagnetAcceptanceTest#suppliedMagnetResolvesAndRendersVideo'
& $gradle --no-daemon ':app:connectedFullAcceptanceTest' `
  "-Pandroid.testInstrumentationRunnerArguments.class=$testClass" `
  "-Pandroid.testInstrumentationRunnerArguments.realMagnetAcceptance=true" `
  "-Pandroid.testInstrumentationRunnerArguments.requireFullPlayback=$($RequireFullPlayback.IsPresent.ToString().ToLowerInvariant())" `
  "-Pandroid.testInstrumentationRunnerArguments.hash=$Hash"
if ($LASTEXITCODE -ne 0) {
    throw "Real BTIH playback acceptance failed. Inspect the Android test logcat artifact; a pass requires video dimensions, a first frame, and either 15 seconds of progress or, with -RequireFullPlayback, playback to the end."
}
Write-Host "Real BTIH playback acceptance passed for $Hash (full playback: $($RequireFullPlayback.IsPresent))."
