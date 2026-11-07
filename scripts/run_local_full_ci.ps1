param([switch]$PublishRelease,[switch]$RemoteBuild)
$ErrorActionPreference = 'Stop'
try { $PSNativeCommandUseErrorActionPreference = $false } catch {}
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root
$python = (Get-Command python -ErrorAction Stop).Source
$gradle = (Get-Command gradle -ErrorAction Stop).Source
$bash = 'C:\Program Files\Git\bin\bash.exe'
if (-not (Test-Path -LiteralPath $bash)) { throw 'Git Bash is required for the shared Android regression runner.' }
$checks = @(
  'scripts/architecture-smoke-check.py','scripts/verify_shared_action_ui.py','scripts/check_repository.py','scripts/check_docs.py',
  'scripts/verify_v0432.py','scripts/verify_v0437.py','scripts/verify_v0438.py','scripts/verify_v0434.py','scripts/verify_v0435.py','scripts/verify_v0430.py',
  'scripts/verify_requirements_workbook.py','scripts/verify_v0429.py','scripts/verify_search_adapters.py','scripts/verify_current_turn.py','scripts/verify_network_site_pipeline.py',
  'scripts/verify_torrent_speed_config.py','scripts/verify_avi_stream_playback.py','scripts/verify_torrent_tuning.py','scripts/verify_network_feature.py',
  'scripts/verify_current_iptv_settings.py','scripts/verify_current_revision.py','scripts/verify_cache_replay_rotation.py',
  'scripts/verify_requested_updates.py',
  'scripts/verify_user_magnet_workflow.py',
  'scripts/verify_local_player_ui.py','scripts/verify_task_replay_controls.py','scripts/verify_update_flow.py',
  'scripts/verify_update_fallback.py','scripts/verify_user_data_retention.py',
  'scripts/verify_release_pipeline.py'
)
foreach ($check in $checks) {
    Write-Host "LOCAL CHECK $check"
    & $python $check
    if ($LASTEXITCODE -ne 0) { throw "Local static check failed: $check" }
}
& powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/build_requirements_workbook.ps1
if ($LASTEXITCODE -ne 0) { throw 'Requirement workbook generation failed.' }
$deviceText = (& adb devices) -join "`n"
if ($deviceText -notmatch '(?m)^emulator-\d+\s+device') { throw 'Start the Android 15 emulator before local full CI.' }
Write-Host 'Building app, Android instrumentation tests, and UI inspector locally.'
& $gradle --no-daemon --max-workers=1 '-Pkotlin.compiler.execution.strategy=in-process' assembleDebug assembleDebugAndroidTest testDebugUnitTest :ui-inspector:assembleDebug
if ($LASTEXITCODE -ne 0) { throw 'Local Gradle build failed.' }
$hadTorrentFixture = Test-Path 'optimization-fixture.json'
$hadSearchFixture = Test-Path 'search-pages-expected.json'
$oldFastUi = $env:FMP_FAST_UI
$fixtureProcesses = @()
try {
    $torrent = Start-Process -FilePath $python -ArgumentList @('scripts/library_fixture.py') -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $env:TEMP 'omni-library-fixture.log') -RedirectStandardError (Join-Path $env:TEMP 'omni-library-fixture.err.log')
    $fixtureProcesses += $torrent
    $search = Start-Process -FilePath $python -ArgumentList @('scripts/search_page_fixture.py') -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $env:TEMP 'omni-search-fixture.log') -RedirectStandardError (Join-Path $env:TEMP 'omni-search-fixture.err.log')
    $fixtureProcesses += $search
    $deadline = [DateTime]::UtcNow.AddMinutes(3)
    while ([DateTime]::UtcNow -lt $deadline -and (-not (Test-Path 'optimization-fixture.json') -or -not (Test-Path 'search-pages-expected.json'))) { Start-Sleep -Seconds 1 }
    if (-not (Test-Path 'optimization-fixture.json')) { throw 'Controlled torrent fixture did not become ready; see %TEMP%\omni-library-fixture.err.log.' }
    if (-not (Test-Path 'search-pages-expected.json')) { throw 'Controlled search fixture did not become ready; see %TEMP%\omni-search-fixture.err.log.' }
    $env:FMP_FAST_UI = '1'
    Write-Host 'Running the same Android 15 instrumented and UI regressions as CI, on the local emulator.'
    & $bash scripts/run_android_regressions.sh
    if ($LASTEXITCODE -ne 0) { throw 'Local Android instrumentation or UI regression failed.' }
} finally {
    if ($oldFastUi) { $env:FMP_FAST_UI = $oldFastUi } else { Remove-Item Env:FMP_FAST_UI -ErrorAction SilentlyContinue }
    foreach ($process in $fixtureProcesses) { if (-not $process.HasExited) { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } }
    if (-not $hadTorrentFixture -and (Test-Path 'optimization-fixture.json')) { Remove-Item -LiteralPath 'optimization-fixture.json' -Force }
    if (-not $hadSearchFixture -and (Test-Path 'search-pages-expected.json')) { Remove-Item -LiteralPath 'search-pages-expected.json' -Force }
}
Write-Host 'LOCAL FULL CI PASSED.'
if (-not $PublishRelease) { return }
$versionLine = Select-String -Path app/build.gradle.kts -Pattern 'versionName = "([0-9]+\.[0-9]+\.[0-9]+)"' | Select-Object -First 1
if (-not $versionLine) { throw 'Could not determine the app version.' }
$version = [regex]::Match($versionLine.Line,'versionName = "([0-9]+\.[0-9]+\.[0-9]+)"').Groups[1].Value
$branch = (git branch --show-current).Trim()
if (-not $branch) { throw 'A named Git branch is required for release publication.' }
foreach ($target in @('main','omni-sync-main')) {
    Write-Host "Pushing locally validated source to origin/$target"
    & git -c http.version=HTTP/1.1 push origin "HEAD:$target"
    if ($LASTEXITCODE -ne 0) { throw "Could not synchronize origin/$target." }
}
if ($RemoteBuild) {
    $localBuild = 'false'
    Write-Host 'Using the compatible remote package build mode.'
} else {
    Write-Host 'Starting the local stable-signing release runner; it will compile and publish APKs from this PC.'
    $runnerScript = Join-Path $PSScriptRoot 'ensure_local_release_runner.ps1'
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $runnerScript -RepositoryRoot $root
    if ($LASTEXITCODE -ne 0) { throw 'The local release runner could not start. Release was stopped before building; no remote APK was downloaded. The legacy remote package mode remains available with -RemoteBuild.' }
    $localBuild = 'true'
}
$dispatch = & gh workflow run library.yml --repo liao-zc/OmniPlayer --ref main -f publish_release=true -f local_ci_passed=true -f local_build=$localBuild 2>&1
if ($LASTEXITCODE -ne 0) { throw "Release package workflow dispatch failed: $dispatch" }
$runMatch = [regex]::Match(($dispatch -join "`n"),'/actions/runs/(\d+)')
if (-not $runMatch.Success) { throw "Could not get release workflow run id: $dispatch" }
$runId = $runMatch.Groups[1].Value
& gh run watch $runId --repo liao-zc/OmniPlayer --exit-status
if ($LASTEXITCODE -ne 0) { throw "Local stable-signed APK build or release failed. See GitHub Actions run $runId." }
if ($localBuild -eq 'true') { Write-Host "Built APKs on this PC and published v$version to both OmniPlayer repositories. Local copies are in dist/v$version." }
else { Write-Host "Published v$version to both OmniPlayer repositories from the compatible remote build; no APK download was retained locally." }
