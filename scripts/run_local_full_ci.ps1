param([switch]$PublishRelease,[switch]$RemoteBuild,[switch]$SkipLiveSiteAcceptance,[switch]$BuildApk)
$ErrorActionPreference = 'Stop'
try { $PSNativeCommandUseErrorActionPreference = $false } catch {}
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root
$environmentSetup = Join-Path $PSScriptRoot 'configure_local_ci_environment.ps1'
& $environmentSetup -RequireJava
$python = $env:OMNI_PYTHON
$bash = $env:OMNI_BASH
$gradle = Join-Path $root 'gradlew.bat'
$stateDirectory = if ($env:OMNI_CI_STATE_DIR) { $env:OMNI_CI_STATE_DIR } else { Join-Path $env:LOCALAPPDATA 'OmniPlayer\ci-state' }
$baseRef = if ($env:OMNI_CI_BASE) { $env:OMNI_CI_BASE } else { 'HEAD' }
$planPath = Join-Path $env:TEMP 'omniplayer-ci-plan.json'
& $python scripts/ci_plan.py plan --base $baseRef --state (Join-Path $stateDirectory 'passes.json') | Set-Content -LiteralPath $planPath -Encoding utf8
if ($LASTEXITCODE -ne 0) { throw 'CI plan calculation failed.' }
$plan = Get-Content -LiteralPath $planPath -Raw | ConvertFrom-Json
if ($plan.full_suite) {
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/build_requirements_workbook.ps1
    if ($LASTEXITCODE -ne 0) { throw 'Requirement workbook generation failed.' }
    & $python scripts/ci_plan.py plan --base $baseRef --state (Join-Path $stateDirectory 'passes.json') | Set-Content -LiteralPath $planPath -Encoding utf8
    if ($LASTEXITCODE -ne 0) { throw 'CI plan recalculation after workbook generation failed.' }
    $plan = Get-Content -LiteralPath $planPath -Raw | ConvertFrom-Json
}
Write-Host ("CI scope: {0}; full suite: {1}; reused suites: {2}; reused checks: {3}" -f ($plan.run_groups -join ','), $plan.full_suite, ($plan.reused_groups -join ','), ($plan.reused_checks.Count))
$checks = @($plan.static_checks)
if ($plan.run_groups.Count -eq 0) { Write-Host 'All affected feature suites have an unchanged successful fingerprint; feature checks will be reused.' }
& $python scripts/ci_plan.py test
if ($LASTEXITCODE -ne 0) { throw 'CI plan self-test failed.' }
foreach ($check in $checks) {
    Write-Host "LOCAL CHECK $check"
    & $python $check
    if ($LASTEXITCODE -ne 0) { throw "Local static check failed: $check" }
}
& $python scripts/ci_plan.py record --base $baseRef --groups= --state (Join-Path $stateDirectory 'passes.json')
if ($LASTEXITCODE -ne 0) { throw 'Could not save successful static check fingerprints.' }
if ($plan.run_groups.Count -gt 0 -and -not $plan.run_android) {
    $unitTargets = @()
    if ($plan.full_suite) { $unitTargets += 'testDebugUnitTest' }
    else { foreach ($group in $plan.run_groups) { $unitTargets += ":${group}:testDebugUnitTest" } }
    Write-Host ("Running only JVM unit tests for: {0}" -f ($plan.run_groups -join ','))
    & $gradle --no-daemon --max-workers=1 '-Pkotlin.compiler.execution.strategy=in-process' '-Dorg.gradle.jvmargs=-Xms96m -Xmx1024m -Xss1m -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2 -XX:ReservedCodeCacheSize=128m -Dfile.encoding=UTF-8' @unitTargets
    if ($LASTEXITCODE -ne 0) { throw 'Scoped Gradle unit tests failed.' }
    & $python scripts/ci_plan.py record --base $baseRef --groups ($plan.run_groups -join ',') --state (Join-Path $stateDirectory 'passes.json')
    if ($LASTEXITCODE -ne 0) { throw 'Could not save successful module test fingerprints.' }
}
if ($plan.run_android) {
    if (-not (Test-Path -LiteralPath $bash)) { throw 'Git Bash is required for feature Android regressions.' }
    $adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
    $emulator = Join-Path $env:ANDROID_HOME 'emulator\emulator.exe'
    $deviceText = (& $adb devices) -join "`n"
    if ($deviceText -notmatch '(?m)^emulator-\d+\s+device') {
        $avds = @(& $emulator -list-avds | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
        if ($avds.Count -eq 0) { throw 'No Android Virtual Device is configured. Create one in Android Studio Device Manager.' }
        $emulatorName = $avds[0].Trim()
        $emulatorLog = Join-Path $env:TEMP 'omniplayer-local-emulator.log'
        $emulatorErrorLog = Join-Path $env:TEMP 'omniplayer-local-emulator-error.log'
        Start-Process -FilePath $emulator -ArgumentList @('-avd',$emulatorName,'-no-window','-gpu','swiftshader_indirect','-noaudio','-no-boot-anim','-no-snapshot','-memory','2048') -RedirectStandardOutput $emulatorLog -RedirectStandardError $emulatorErrorLog -WindowStyle Hidden | Out-Null
        $deadline = [DateTime]::UtcNow.AddMinutes(10)
        do {
            Start-Sleep -Seconds 3
            $deviceText = (& $adb devices) -join "`n"
            $serial = [regex]::Match($deviceText,'(?m)^(emulator-\d+)\s+device').Groups[1].Value
        } while (-not $serial -and [DateTime]::UtcNow -lt $deadline)
        if (-not $serial) {
            if (Test-Path -LiteralPath $emulatorLog) { Get-Content -LiteralPath $emulatorLog -Tail 60 }
            if (Test-Path -LiteralPath $emulatorErrorLog) { Get-Content -LiteralPath $emulatorErrorLog -Tail 60 }
            throw "Android emulator '$emulatorName' did not start."
        }
        $bootDeadline = [DateTime]::UtcNow.AddMinutes(5)
        do {
            Start-Sleep -Seconds 3
            $boot = (& $adb -s $serial shell getprop sys.boot_completed | Out-String).Trim()
        } while ($boot -ne '1' -and [DateTime]::UtcNow -lt $bootDeadline)
        if ($boot -ne '1') { throw "Android emulator '$emulatorName' did not finish booting." }
    }
}
if ($plan.run_android) {
    Write-Host 'Building the app and the selected feature regression targets locally.'
    $gradleTargets = @('assembleDebug')
    $gradleTargets += @('assembleDebugAndroidTest')
    if ($plan.full_suite) { $gradleTargets += @('testDebugUnitTest') }
    else { foreach ($group in $plan.run_groups) { $gradleTargets += ":${group}:testDebugUnitTest" } }
    $gradleTargets += ':ui-inspector:assembleDebug'
    & $gradle --no-daemon --max-workers=1 '-Pkotlin.compiler.execution.strategy=in-process' '-Dorg.gradle.jvmargs=-Xms96m -Xmx1024m -Xss1m -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2 -XX:ReservedCodeCacheSize=128m -Dfile.encoding=UTF-8' @gradleTargets
    if ($LASTEXITCODE -ne 0) { throw 'Local Gradle build failed.' }
} else {
    Write-Host 'No invalidated Android suites; Gradle compilation and emulator startup are skipped.'
}
$temporaryFixtures = @('optimization-fixture.json', 'search-pages-expected.json', 'format-fixtures.json')
# These files are generated by the local CI fixture servers. Remove stale runs
# before starting so the Android tests cannot race against old fixture data.
foreach ($fixture in $temporaryFixtures) { if (Test-Path -LiteralPath $fixture) { Remove-Item -LiteralPath $fixture -Force } }
if ($plan.run_android) {
$oldFastUi = $env:FMP_FAST_UI
$oldSkipLiveSiteAcceptance = $env:OMNI_SKIP_LIVE_SITE_ACCEPTANCE
$oldPythonBin = $env:PYTHON_BIN
$fixtureProcesses = @()
try {
    if ($plan.run_groups -contains 'network') {
        $networkProxyPort = 18888
        $proxy = Start-Process -FilePath $python -ArgumentList @('scripts/search_test_proxy.py') -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $env:TEMP 'omni-search-proxy.log') -RedirectStandardError (Join-Path $env:TEMP 'omni-search-proxy.err.log')
        $fixtureProcesses += $proxy
        $proxyReady = $false
        for ($attempt = 0; $attempt -lt 30 -and -not $proxyReady; $attempt++) {
            try { $client = [Net.Sockets.TcpClient]::new(); $client.Connect('127.0.0.1', $networkProxyPort); $client.Dispose(); $proxyReady = $true } catch { Start-Sleep -Milliseconds 250 }
        }
        if (-not $proxyReady) { throw 'Live-search test proxy did not start; see %TEMP%\omni-search-proxy.err.log.' }
        & adb reverse "tcp:$networkProxyPort" "tcp:$networkProxyPort"
        if ($LASTEXITCODE -ne 0) { throw 'Could not forward the local live-search proxy to the Android emulator.' }
        $env:OMNI_NETWORK_TEST_PROXY_PORT = "$networkProxyPort"
    }
    if ($plan.run_groups -contains 'magnet') {
        if ($plan.ui_checks -contains 'scripts/verify_search_pages.py') {
            $search = Start-Process -FilePath $python -ArgumentList @('scripts/search_page_fixture.py') -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $env:TEMP 'omni-search-fixture.log') -RedirectStandardError (Join-Path $env:TEMP 'omni-search-fixture.err.log')
            $fixtureProcesses += $search
            $deadline = [DateTime]::UtcNow.AddMinutes(2)
            while ([DateTime]::UtcNow -lt $deadline -and -not (Test-Path 'search-pages-expected.json')) { Start-Sleep -Seconds 1 }
            if (-not (Test-Path 'search-pages-expected.json')) { throw 'Search pagination fixture did not become ready; see %TEMP%\omni-search-fixture.err.log.' }
            $searchReady = $false
            for ($attempt = 0; $attempt -lt 40 -and -not $searchReady; $attempt++) {
                try { $client = [Net.Sockets.TcpClient]::new(); $client.Connect('127.0.0.1', 8899); $client.Dispose(); $searchReady = $true }
                catch { Start-Sleep -Milliseconds 250 }
            }
            if (-not $searchReady) { throw 'Controlled search fixture did not listen on port 8899; see %TEMP%\omni-search-fixture.err.log.' }
        }
        if ($plan.video_format_check) {
            $formats = Start-Process -FilePath $python -ArgumentList @('scripts/video_format_fixture.py') -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $env:TEMP 'omni-video-formats.log') -RedirectStandardError (Join-Path $env:TEMP 'omni-video-formats.err.log')
            $fixtureProcesses += $formats
            $deadline = [DateTime]::UtcNow.AddMinutes(4)
            while ([DateTime]::UtcNow -lt $deadline -and -not (Test-Path 'format-fixtures.json')) { Start-Sleep -Seconds 1 }
            if (-not (Test-Path 'format-fixtures.json')) { throw 'Video codec fixtures did not become ready; see %TEMP%\omni-video-formats.err.log.' }
        }
    }
    $env:FMP_FAST_UI = '1'
    $env:PYTHON_BIN = $python
    $env:OMNI_CI_GROUPS = ($plan.run_groups -join ',')
    $env:OMNI_CI_ANDROID_TESTS = ($plan.android_tests -join ',')
    $env:OMNI_CI_UI_CHECKS = ($plan.ui_checks -join ',')
    if ($SkipLiveSiteAcceptance) {
        $env:OMNI_SKIP_LIVE_SITE_ACCEPTANCE = '1'
        Write-Host 'External provider checks are unavailable; those cases remain pending while local tests run.'
    } else { $env:OMNI_SKIP_LIVE_SITE_ACCEPTANCE = '0' }
    Write-Host 'Running the same Android 15 instrumented and UI regressions as CI, on the local emulator.'
    & $bash scripts/run_android_regressions.sh
    if ($LASTEXITCODE -ne 0) { throw 'Local Android instrumentation or UI regression failed.' }
    if ($plan.video_format_check -or $plan.full_suite) {
        Write-Host 'Checking real playback for 16 container/codec combinations plus invalid media recovery.'
        & $python scripts/verify_video_formats.py
        if ($LASTEXITCODE -ne 0) { throw 'Video container/codec playback acceptance failed.' }
    }
    if ($plan.run_groups.Count -gt 0) {
        $passedGroups = @($plan.run_groups)
        if ($SkipLiveSiteAcceptance) { $passedGroups = @($passedGroups | Where-Object { $_ -ne 'network' }) }
        & $python scripts/ci_plan.py record --base $baseRef --groups ($passedGroups -join ',') --state (Join-Path $stateDirectory 'passes.json')
        if ($LASTEXITCODE -ne 0) { throw 'Could not save successful CI fingerprints.' }
    }
} finally {
    if ($oldFastUi) { $env:FMP_FAST_UI = $oldFastUi } else { Remove-Item Env:FMP_FAST_UI -ErrorAction SilentlyContinue }
    if ($oldSkipLiveSiteAcceptance) { $env:OMNI_SKIP_LIVE_SITE_ACCEPTANCE = $oldSkipLiveSiteAcceptance } else { Remove-Item Env:OMNI_SKIP_LIVE_SITE_ACCEPTANCE -ErrorAction SilentlyContinue }
    if ($oldPythonBin) { $env:PYTHON_BIN = $oldPythonBin } else { Remove-Item Env:PYTHON_BIN -ErrorAction SilentlyContinue }
    Remove-Item Env:OMNI_NETWORK_TEST_PROXY_PORT -ErrorAction SilentlyContinue
    Remove-Item Env:OMNI_CI_GROUPS -ErrorAction SilentlyContinue
    Remove-Item Env:OMNI_CI_ANDROID_TESTS -ErrorAction SilentlyContinue
    Remove-Item Env:OMNI_CI_UI_CHECKS -ErrorAction SilentlyContinue
    try { & adb reverse --remove tcp:18888 2>$null | Out-Null } catch { }
    # The rule is optional and may already be absent; keep that cleanup result
    # from leaking as the PowerShell script's final native exit code.
    $LASTEXITCODE = 0
    foreach ($process in $fixtureProcesses) { if (-not $process.HasExited) { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue } }
    foreach ($fixture in $temporaryFixtures) { if (Test-Path -LiteralPath $fixture) { Remove-Item -LiteralPath $fixture -Force } }
    $generatedFormatData = Join-Path $root 'format-data'
    if ((Test-Path -LiteralPath $generatedFormatData) -and (Resolve-Path -LiteralPath $generatedFormatData).Path -eq $generatedFormatData) {
        Remove-Item -LiteralPath $generatedFormatData -Recurse -Force
    }
}
} else {
    Write-Host 'No Android regression class is affected; emulator startup and device fixtures are skipped.'
    & $python scripts/ci_plan.py record --base $baseRef --groups= --state (Join-Path $stateDirectory 'passes.json')
    if ($LASTEXITCODE -ne 0) { throw 'Could not save successful static check fingerprints.' }
}
Write-Host 'LOCAL SELECTED CI PASSED.'
if ($BuildApk) {
    Write-Host 'Building and verifying the debug APK after all selected CI checks passed.'
    & (Join-Path $PSScriptRoot 'build_local_apk.ps1')
    if ($LASTEXITCODE -ne 0) { throw 'Local APK compilation or signature verification failed.' }
}
if (-not $PublishRelease) { exit 0 }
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
if (($plan.run_groups -contains 'network') -and -not $SkipLiveSiteAcceptance) {
    Write-Host 'Running hosted Bilibili episode and public playback acceptance before publishing.'
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'run_bilibili_remote_acceptance.ps1') -Repository 'liao-zc/OmniPlayer' -Ref 'main'
    if ($LASTEXITCODE -ne 0) { throw 'Hosted Bilibili episode acceptance failed; release was not published.' }
} else {
    Write-Host 'No network playback code changed; external website acceptance is reused and not dispatched.'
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
