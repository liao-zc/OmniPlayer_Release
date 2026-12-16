param(
    [Parameter(Mandatory=$true)][string]$RepositoryRoot,
    [switch]$StartOnly
)
$ErrorActionPreference = 'Stop'
$env:GIT_AUTO_PULL_POST_CHECKOUT = '1'
try { $PSNativeCommandUseErrorActionPreference = $false } catch {}
$gitBashDirectory = Join-Path $env:ProgramFiles 'Git\bin'
if (Test-Path -LiteralPath (Join-Path $gitBashDirectory 'bash.exe')) { $env:PATH = "$gitBashDirectory;$env:PATH" }
$repository = 'liao-zc/OmniPlayer'
$runnerName = "$env:COMPUTERNAME-OmniPlayer-release"
$runnerRoot = Join-Path $env:LOCALAPPDATA 'OmniPlayer\actions-runner'
$repositoryRoot = (Resolve-Path -LiteralPath $RepositoryRoot).Path
$env:OMNIPLAYER_LOCAL_RELEASE_OUTPUT = Join-Path $repositoryRoot 'dist'
$localSourceConfig = Join-Path $runnerRoot 'omniplayer-local-source-path.txt'
$localReleaseOutputConfig = Join-Path $runnerRoot 'omniplayer-local-release-output.txt'
New-Item -ItemType Directory -Path $runnerRoot -Force | Out-Null
[IO.File]::WriteAllText($localSourceConfig, $repositoryRoot, [Text.UTF8Encoding]::new($false))
[IO.File]::WriteAllText($localReleaseOutputConfig, $env:OMNIPLAYER_LOCAL_RELEASE_OUTPUT, [Text.UTF8Encoding]::new($false))
if (-not $env:OMNI_LOCAL_SOURCE_PATH) { $env:OMNI_LOCAL_SOURCE_PATH = $repositoryRoot }
if (-not $StartOnly) {
    $branch = (& git -C $repositoryRoot branch --show-current).Trim()
    if (-not $branch) { throw 'A named local source branch is required.' }
    $runnerWorkspace = Join-Path $runnerRoot '_work\OmniPlayer\OmniPlayer'
    $releaseCheckout = Join-Path $runnerWorkspace 'release-work'
    $seedCheckout = Join-Path $runnerWorkspace ("release-work-seed-" + (& git -C $repositoryRoot rev-parse --short HEAD).Trim())
    New-Item -ItemType Directory -Path $runnerWorkspace -Force | Out-Null
    $workspaceFull = [IO.Path]::GetFullPath((Resolve-Path -LiteralPath $runnerWorkspace).Path).TrimEnd('\') + '\'
    $seedFull = [IO.Path]::GetFullPath($seedCheckout)
    if (-not $seedFull.StartsWith($workspaceFull,[StringComparison]::OrdinalIgnoreCase) -or (Split-Path -Leaf $seedFull) -notlike 'release-work-seed-*') {
        throw "Refusing to seed an unexpected local runner path: $seedFull"
    }
    if (Test-Path -LiteralPath $seedCheckout) { Remove-Item -LiteralPath $seedCheckout -Recurse -Force -ErrorAction SilentlyContinue }
    & git clone --shared --branch $branch $repositoryRoot $seedCheckout
    if ($LASTEXITCODE -ne 0) { throw 'Could not seed the local release workspace from the validated source checkout.' }
    if (Test-Path -LiteralPath $releaseCheckout) {
        $checkoutFull = [IO.Path]::GetFullPath((Resolve-Path -LiteralPath $releaseCheckout).Path)
        if (-not $checkoutFull.StartsWith($workspaceFull,[StringComparison]::OrdinalIgnoreCase) -or (Split-Path -Leaf $checkoutFull) -ne 'release-work') {
            throw "Refusing to replace an unexpected local runner path: $checkoutFull"
        }
        # Preserve the stale runner workspace and atomically put the clean seed at
        # the fixed Actions working-directory path. This avoids recursive deletion
        # races with Gradle's transient build files on Windows.
        $staleCheckout = Join-Path $runnerWorkspace ("release-work-stale-" + (Get-Date -Format 'yyyyMMdd-HHmmss'))
        Move-Item -LiteralPath $checkoutFull -Destination $staleCheckout
    }
    Move-Item -LiteralPath $seedCheckout -Destination $releaseCheckout
}

function Get-RegisteredRunner {
    $all = & gh api "repos/$repository/actions/runners" --jq '.runners[] | [.name,.status,.busy] | @tsv' 2>$null
    if ($LASTEXITCODE -ne 0) { throw "Cannot query this repository's self-hosted runners. Check the local GitHub CLI login." }
    $items = $all | Where-Object { $_.StartsWith("$runnerName`t",[StringComparison]::OrdinalIgnoreCase) } | Select-Object -First 1
    if ($items) { return (($items -split "`t")[1..2]) }
    return $null
}

if ([string]::IsNullOrWhiteSpace($env:GH_TOKEN)) {
    $credentialRequest = "protocol=https`nhost=github.com`n`n"
    $credentialResponse = $credentialRequest | & git credential fill
    if ($LASTEXITCODE -ne 0) { throw 'Could not read the existing GitHub credential for the local release runner.' }
    $credentialPassword = $credentialResponse | Where-Object { $_.StartsWith('password=',[StringComparison]::Ordinal) } | Select-Object -First 1
    if (-not $credentialPassword) { throw 'No GitHub credential is available to manage the local release runner.' }
    $env:GH_TOKEN = $credentialPassword.Substring(9)
    Remove-Variable credentialRequest,credentialResponse,credentialPassword
}
& gh auth status *> $null
if ($LASTEXITCODE -ne 0) { throw 'Sign in with GitHub CLI before starting the local release runner.' }

$runnerConfig = Join-Path $runnerRoot '.runner'
$existingRunner = Get-RegisteredRunner
if (-not (Test-Path -LiteralPath $runnerConfig) -and $existingRunner) {
    throw "GitHub already has runner '$runnerName' with status '$($existingRunner[0])', but this folder has no runner configuration. Refusing to register a duplicate; restore the existing runner installation first."
}

if (-not (Test-Path -LiteralPath $runnerConfig)) {
    if ($StartOnly) { throw 'The local OmniPlayer release runner has not been configured.' }
    New-Item -ItemType Directory -Path $runnerRoot -Force | Out-Null
    $release = Invoke-RestMethod -Headers @{ 'User-Agent'='OmniPlayer-release-runner' } -Uri 'https://api.github.com/repos/actions/runner/releases/latest'
    $runnerAsset = $release.assets | Where-Object { $_.name -eq "actions-runner-win-x64-$($release.tag_name.TrimStart('v')).zip" } | Select-Object -First 1
    if (-not $runnerAsset) { throw 'Could not find the official Windows x64 GitHub Actions runner package.' }
    $archivePath = Join-Path $env:TEMP ("omniplayer-runner-" + [guid]::NewGuid().ToString('N') + '.zip')
    try {
        Invoke-WebRequest -UseBasicParsing -Uri $runnerAsset.browser_download_url -OutFile $archivePath
        Expand-Archive -LiteralPath $archivePath -DestinationPath $runnerRoot -Force
    } finally {
        if (Test-Path -LiteralPath $archivePath) { Remove-Item -LiteralPath $archivePath -Force }
    }
    $registrationToken = (& gh api "repos/$repository/actions/runners/registration-token" --method POST --jq .token | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($registrationToken)) { throw 'Could not obtain a short-lived runner registration token.' }
    Push-Location $runnerRoot
    try {
        & .\config.cmd --unattended --url "https://github.com/$repository" --token $registrationToken --name $runnerName --labels omniplayer-release --work _work --replace *> $null
        if ($LASTEXITCODE -ne 0) { throw 'Could not register the local release runner.' }
    } finally {
        Pop-Location
        $registrationToken = $null
    }
}

$runner = Get-RegisteredRunner
if ($runner -and $runner[0] -eq 'online') {
    Write-Host 'The local release runner is online.'
    return
}

$runnerCmd = Join-Path $runnerRoot 'run.cmd'
if (-not (Test-Path -LiteralPath $runnerCmd)) { throw 'The local release runner installation is incomplete.' }
Start-Process -FilePath $env:ComSpec -ArgumentList @('/c', 'set "GH_TOKEN=" && run.cmd') -WorkingDirectory $runnerRoot -WindowStyle Hidden

# Keep the runner available for later release requests after sign-in or reboot.
$startupScript = Join-Path $PSScriptRoot 'ensure_local_release_runner.ps1'
$powershellPath = (Get-Command powershell.exe).Source
$taskArgs = "-NoProfile -ExecutionPolicy Bypass -File `"$startupScript`" -RepositoryRoot `"$repositoryRoot`" -StartOnly"
$action = New-ScheduledTaskAction -Execute $powershellPath -Argument $taskArgs
$trigger = New-ScheduledTaskTrigger -AtLogOn -User "$env:USERDOMAIN\$env:USERNAME"
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -ExecutionTimeLimit ([TimeSpan]::Zero)
try {
    Register-ScheduledTask -TaskName 'OmniPlayer Local Release Runner' -Action $action -Trigger $trigger -Settings $settings -Description 'Runs OmniPlayer release builds on this PC using encrypted GitHub Actions signing secrets.' -Force | Out-Null
} catch {
    Write-Warning 'Could not add the optional logon startup task; this release run will still work. The local runner will start again automatically when the release script runs.'
}

$deadline = [DateTime]::UtcNow.AddMinutes(2)
do {
    Start-Sleep -Seconds 3
    $runner = Get-RegisteredRunner
    if ($runner -and $runner[0] -eq 'online') {
        Write-Host 'The local release runner is online and will compile APKs on this PC.'
        return
    }
} while ([DateTime]::UtcNow -lt $deadline)
throw 'The local release runner did not come online. Check GitHub Actions runner connectivity.'
