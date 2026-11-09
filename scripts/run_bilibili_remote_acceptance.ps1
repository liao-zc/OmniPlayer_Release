param([string]$Repository = 'liao-zc/OmniPlayer', [string]$Ref = 'main')
$ErrorActionPreference = 'Stop'
$dispatch = & gh workflow run network-site-acceptance.yml --repo $Repository --ref $Ref 2>&1
if ($LASTEXITCODE -ne 0) { throw "Could not dispatch Bilibili acceptance: $($dispatch -join "`n")" }
$output = $dispatch -join "`n"
$match = [regex]::Match($output, '/actions/runs/(\d+)')
if (-not $match.Success) {
    $runId = (& gh run list --repo $Repository --workflow network-site-acceptance.yml --branch $Ref --limit 1 --json databaseId --jq '.[0].databaseId' | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or -not $runId) { throw "Could not find the dispatched Bilibili acceptance run: $output" }
} else { $runId = $match.Groups[1].Value }
Write-Host "Waiting for hosted Bilibili episode acceptance run $runId."
& gh run watch $runId --repo $Repository --exit-status
if ($LASTEXITCODE -ne 0) { throw "Hosted Bilibili episode and public playback acceptance failed: https://github.com/$Repository/actions/runs/$runId" }
Write-Host "Hosted Bilibili episode and public playback acceptance passed: https://github.com/$Repository/actions/runs/$runId"
