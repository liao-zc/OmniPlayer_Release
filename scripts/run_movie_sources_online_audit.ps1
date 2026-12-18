param(
    [string[]]$SourceIds = @(),
    [string[]]$DeviceIds = @(),
    [string]$Queries = '哪吒,庆余年,流浪地球,鬼灭之刃,海贼王,蜘蛛侠',
    [ValidateRange(1, 6)][int]$MaxQueries = 2,
    [ValidateSet('search', 'discovery', 'provider-sample', 'home-provider')][string]$Mode = 'search',
    [ValidateRange(1, 5)][int]$DiagnosticProviderLimit = 1,
    [ValidateRange(1, 60)][int]$FocusedProviderTimeoutSeconds = 12,
    [string]$DiagnosticQuery = '哪吒',
    [ValidateRange(1, 60)][int]$TimeoutMinutes = 20
)

$ErrorActionPreference = 'Stop'
$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$adbPath = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$testApkPath = Join-Path $repositoryRoot 'movie\build\outputs\apk\androidTest\debug\movie-debug-androidTest.apk'
$runner = 'com.omniplayer.movie.test/androidx.test.runner.AndroidJUnitRunner'
$testClass = 'com.omniplayer.movie.MovieSourcesSearchAuditTest'

if (-not (Test-Path -LiteralPath $adbPath)) { throw "ADB not found: $adbPath" }
if (-not $SourceIds -or $SourceIds.Count -eq 0) {
    $sourceCatalog = Get-Content -Raw -Encoding UTF8 (Join-Path $repositoryRoot 'movie\src\main\assets\features\movie\sources.json') | ConvertFrom-Json
    $SourceIds = @($sourceCatalog.sources | ForEach-Object { $_.id })
} else {
    $SourceIds = @($SourceIds | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
}
if (-not $DeviceIds -or $DeviceIds.Count -eq 0) {
    $deviceLines = @(& $adbPath devices)
    $DeviceIds = @($deviceLines | ForEach-Object {
        if ($_.Trim() -match '^(\S+)\s+device(?:\s|$)') { $Matches[1] }
    })
} else {
    $DeviceIds = @($DeviceIds | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ })
}
if ($DeviceIds.Count -eq 0) { throw 'No online Android emulator or device found.' }
foreach ($deviceId in $DeviceIds) {
    $deviceProxy = (& $adbPath -s $deviceId shell settings get global http_proxy).Trim()
    if ($deviceProxy -eq '10.0.2.2:18888') {
        if (-not (Get-NetTCPConnection -LocalPort 18888 -State Listen -ErrorAction SilentlyContinue)) {
            throw "The emulator $deviceId uses the local proxy, but port 18888 has no listener. Refusing false source failures."
        }
        & $adbPath -s $deviceId reverse tcp:18888 tcp:18888 | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Could not expose the local HTTP(S) test proxy to $deviceId." }
    }
}

Push-Location $repositoryRoot
try {
    $buildLog = Join-Path $repositoryRoot 'movie\build\reports\source-audit-assemble.log'
    $previousErrorActionPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    & '.\gradlew.bat' --no-daemon --console=plain --quiet :movie:assembleDebugAndroidTest *> $buildLog
    $buildExitCode = $LASTEXITCODE
    $ErrorActionPreference = $previousErrorActionPreference
    if ($buildExitCode -ne 0) {
        Get-Content -LiteralPath $buildLog
        throw 'Could not assemble the movie source audit APK.'
    }
} finally {
    $ErrorActionPreference = $previousErrorActionPreference
    Pop-Location
}
if (-not (Test-Path -LiteralPath $testApkPath)) { throw "Movie audit APK not found: $testApkPath" }

$runId = (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
$reportDirectory = Join-Path $repositoryRoot "movie\build\reports\source-audit\$runId"
New-Item -ItemType Directory -Path $reportDirectory -Force | Out-Null
$shards = @{}
foreach ($deviceId in $DeviceIds) { $shards[$deviceId] = [System.Collections.Generic.List[string]]::new() }
for ($index = 0; $index -lt $SourceIds.Count; $index++) {
    $deviceId = $DeviceIds[$index % $DeviceIds.Count]
    $shards[$deviceId].Add($SourceIds[$index])
}

$jobs = @()
foreach ($deviceId in $DeviceIds) {
    $installOutput = & $adbPath -s $deviceId install -r $testApkPath 2>&1
    if ($LASTEXITCODE -ne 0) { throw "Could not install audit APK on $deviceId`: $installOutput" }
    $ids = $shards[$deviceId] -join ','
    if ([string]::IsNullOrWhiteSpace($ids)) { continue }
    $stdoutPath = Join-Path $reportDirectory "$deviceId.instrumentation.txt"
    $stderrPath = Join-Path $reportDirectory "$deviceId.stderr.txt"
    $arguments = @(
        '-s', $deviceId, 'shell', 'am', 'instrument', '-w', '-r',
        '-e', 'class', $testClass,
        '-e', 'movieSourcesSearchAudit', 'true',
        '-e', 'movieSourcesSearchAuditRunId', $runId,
        '-e', 'movieSourcesSearchSourceIds', $ids,
        '-e', 'movieSourcesSearchQueries', $Queries,
        '-e', 'movieSourcesSearchMaxQueries', [string]$MaxQueries
    )
    if ($Mode -eq 'discovery') {
        $arguments += @('-e', 'movieSourcesSearchDiscoveryOnly', 'true')
    } elseif ($Mode -eq 'provider-sample') {
        $arguments += @(
            '-e', 'movieSourcesSearchDiagnosticSourceIds', $ids,
            '-e', 'movieSourcesSearchDiagnosticOnly', 'true',
            '-e', 'movieSourcesSearchDiagnosticProviderLimit', [string]$DiagnosticProviderLimit,
            '-e', 'movieSourcesSearchDiagnosticQuery', $DiagnosticQuery,
            '-e', 'movieSourcesSearchFocusedProviderTimeoutMs', [string]($FocusedProviderTimeoutSeconds * 1000)
        )
    } elseif ($Mode -eq 'home-provider') {
        $arguments += @(
            '-e', 'movieSourcesSearchHomeProviderDiagnostics', 'true',
            '-e', 'movieSourcesSearchDiagnosticProviderLimit', [string]$DiagnosticProviderLimit,
            '-e', 'movieSourcesSearchFocusedProviderTimeoutMs', [string]($FocusedProviderTimeoutSeconds * 1000)
        )
    }
    $arguments += $runner
    $process = Start-Process -FilePath $adbPath -ArgumentList $arguments -PassThru -NoNewWindow `
        -RedirectStandardOutput $stdoutPath -RedirectStandardError $stderrPath
    $jobs += [pscustomobject]@{ DeviceId = $deviceId; Process = $process; SourceIds = $ids; Stdout = $stdoutPath; Stderr = $stderrPath }
    Write-Host "Started ${deviceId}: $ids"
}

$deadline = [DateTime]::UtcNow.AddMinutes($TimeoutMinutes)
$nextProgressAt = [DateTime]::UtcNow
$reportedProgress = @{}
while (@($jobs | Where-Object { -not $_.Process.HasExited }).Count -gt 0) {
    if ([DateTime]::UtcNow -ge $deadline) {
        foreach ($job in $jobs | Where-Object { -not $_.Process.HasExited }) {
            Stop-Process -Id $job.Process.Id -Force -ErrorAction SilentlyContinue
            & $adbPath -s $job.DeviceId shell am force-stop com.omniplayer.movie.test | Out-Null
        }
        throw "Movie source audit exceeded $TimeoutMinutes minutes. Partial results are in $reportDirectory."
    }
    if ([DateTime]::UtcNow -ge $nextProgressAt) {
        foreach ($job in $jobs) {
            $progressLines = & $adbPath -s $job.DeviceId logcat -d -t 500 -v brief -s MovieSourcesSearchAudit:I MovieSourcesProviderDiagnostic:I
            foreach ($line in $progressLines | Where-Object { $_ -match [regex]::Escape($runId) }) {
                $key = "$($job.DeviceId)|$line"
                if (-not $reportedProgress.ContainsKey($key)) {
                    $reportedProgress[$key] = $true
                    Write-Host ('PROGRESS ' + $line.Substring(0, [Math]::Min($line.Length, 500)))
                }
            }
        }
        $nextProgressAt = [DateTime]::UtcNow.AddSeconds(12)
    }
    Start-Sleep -Seconds 2
}

$failed = $false
foreach ($job in $jobs) {
    $job.Process.Refresh()
    $job.Process.WaitForExit()
    $instrumentationOutput = Get-Content -Raw -LiteralPath $job.Stdout
    $testPassed = $instrumentationOutput -match 'OK \(1 test\)' -and $instrumentationOutput -notmatch 'FAILURES!!!|INSTRUMENTATION_FAILED'
    if (-not $testPassed) { $failed = $true }
    $logPath = Join-Path $reportDirectory "$($job.DeviceId).audit.log"
    $logLines = & $adbPath -s $job.DeviceId logcat -d -t 20000 -v brief
    $runLines = @($logLines | Where-Object { $_ -match [regex]::Escape($runId) })
    [IO.File]::WriteAllLines($logPath, $runLines, [Text.UTF8Encoding]::new($false))
    $resultLabel = if (-not $testPassed) { 'failed' } elseif ($Mode -eq 'search') { 'search audit passed' } else { 'diagnostic harness completed' }
    Write-Host "=== $($job.DeviceId): $($job.SourceIds) ($resultLabel) ==="
    $instrumentationOutput
    Get-Content -LiteralPath $logPath | Select-String '\|SUMMARY\||\|(PASS|FAIL|SKIP_|UNVERIFIED_|FOCUSED_)'
}

Write-Host "Audit logs: $reportDirectory"
if ($failed) { exit 1 }
