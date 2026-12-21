param(
    [Parameter(Mandatory=$true)][string]$Version,
    [string]$SourceRepository = 'liao-zc/OmniPlayer',
    [string]$ReleaseRepository = 'liao-zc/OmniPlayer_Release'
)
$ErrorActionPreference = 'Stop'
try { $PSNativeCommandUseErrorActionPreference = $false } catch {}
$normalized = $Version.Trim().TrimStart('v')
if ($normalized -notmatch '^\d+\.\d+\.\d+$') { throw "Invalid semantic version: $Version" }
$tag = "v$normalized"
$existing = $null
try {
    $existingOutput = & gh release view $tag --repo $ReleaseRepository --json tagName,isDraft,assets 2>&1
    if ($LASTEXITCODE -eq 0) { $existing = ($existingOutput -join "`n") | ConvertFrom-Json }
} catch {
    # A missing release is expected on first publication.
}
$apiRelease = & gh api "repos/$SourceRepository/releases/tags/$tag" | ConvertFrom-Json
if ($LASTEXITCODE -ne 0 -or -not $apiRelease) { throw "Could not read $tag from $SourceRepository." }
$primary = & gh release view $tag --repo $SourceRepository --json name,isDraft,isPrerelease | ConvertFrom-Json
if ($LASTEXITCODE -ne 0) { throw "Could not read $tag from $SourceRepository." }
if ($primary.isDraft -or $primary.isPrerelease) { throw "Only a published stable release can be mirrored: $tag" }
$expectedNames = @("OmniPlayer-$normalized-arm64-v8a.apk", "OmniPlayer-$normalized-armeabi-v7a.apk", "OmniPlayer-$normalized-x86.apk", "OmniPlayer-$normalized-x86_64.apk", 'SHA256SUMS', 'APK-SIZES.txt')
if ($apiRelease.assets | Where-Object { $_.name -eq 'update-manifest.json' }) {
    $expectedNames += 'update-manifest.json'
}
if ($existing) {
    if ($existing.isDraft -or $existing.isPrerelease) { throw "$ReleaseRepository has a non-stable $tag release; refusing to overwrite it." }
    foreach ($assetName in $expectedNames) {
        $sourceAsset = $apiRelease.assets | Where-Object { $_.name -eq $assetName } | Select-Object -First 1
        $mirrorAsset = $existing.assets | Where-Object { $_.name -eq $assetName } | Select-Object -First 1
        if (-not $sourceAsset -or -not $mirrorAsset) {
            throw "$ReleaseRepository already has $tag with a missing or mismatched asset: $assetName"
        }
        if ($assetName -ne 'update-manifest.json' -and [long]$sourceAsset.size -ne [long]$mirrorAsset.size) {
            throw "$ReleaseRepository already has $tag with a missing or mismatched asset: $assetName"
        }
        if ($assetName -ne 'update-manifest.json' -and $sourceAsset.digest -and $mirrorAsset.digest -and $sourceAsset.digest -ne $mirrorAsset.digest) {
            throw "$ReleaseRepository already has $tag with different asset contents: $assetName"
        }
    }
    Write-Host "$ReleaseRepository already contains the same validated assets for $tag; no download or upload is needed."
    return
}
# PowerShell can decode native gh stdout using the active Windows code page.
# Fetch notes as Base64 so Unicode survives the gh -> PowerShell -> file path.
$releaseNotesBase64 = (& gh api "repos/$SourceRepository/releases/tags/$tag" --jq '.body | @base64' | Out-String).Trim()
if ($LASTEXITCODE -ne 0) { throw "Could not read UTF-8 release notes for $tag from $SourceRepository." }
try {
    $releaseNotes = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($releaseNotesBase64))
} catch {
    throw "Release notes for $tag were not valid Base64 UTF-8: $_"
}
$mirrorRoot = Join-Path $env:TEMP ("OmniPlayer-release-mirror-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $mirrorRoot | Out-Null
try {
    $repositoryRoot = Split-Path $PSScriptRoot -Parent
    $localReleaseRoot = Join-Path $repositoryRoot "dist/v$normalized"
    $apkNames = @($expectedNames | Where-Object { $_ -like '*.apk' })
    $localApks = @($apkNames | ForEach-Object { Join-Path $localReleaseRoot $_ } | Where-Object { Test-Path -LiteralPath $_ })
    if ($localApks.Count -eq 4 -and (Test-Path (Join-Path $localReleaseRoot 'SHA256SUMS')) -and (Test-Path (Join-Path $localReleaseRoot 'APK-SIZES.txt'))) {
        # Local full-CI release jobs already built and checked each ABI. Reuse
        # those files to avoid downloading hundreds of MB from a private repo.
        foreach ($path in $localApks) { Copy-Item -LiteralPath $path -Destination $mirrorRoot }
        Copy-Item -LiteralPath (Join-Path $localReleaseRoot 'SHA256SUMS') -Destination $mirrorRoot
        Copy-Item -LiteralPath (Join-Path $localReleaseRoot 'APK-SIZES.txt') -Destination $mirrorRoot
    } else {
        # Private repositories return 404 through unauthenticated browser-download URLs.
        $token = (& gh auth token).Trim()
        if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($token)) { throw 'GitHub authentication is required to fetch release assets.' }
        $previousProgressPreference = $ProgressPreference
        $ProgressPreference = 'SilentlyContinue'
        try {
            $requiredNames = $expectedNames
            foreach ($assetName in $requiredNames) {
                $asset = $apiRelease.assets | Where-Object { $_.name -eq $assetName } | Select-Object -First 1
                if (-not $asset) { throw "Release asset is missing from $SourceRepository`: $assetName" }
                $targetPath = Join-Path $mirrorRoot $assetName
                Invoke-WebRequest -UseBasicParsing -Uri $asset.url -Headers @{ Authorization = "Bearer $token"; Accept = 'application/octet-stream' } -OutFile $targetPath -TimeoutSec 600
                if ((Get-Item -LiteralPath $targetPath).Length -ne [long]$asset.size) { throw "Incomplete release asset download: $assetName" }
            }
        } finally {
            $token = $null
            $ProgressPreference = $previousProgressPreference
        }
    }
    $apks = @(Get-ChildItem -LiteralPath $mirrorRoot -Filter "OmniPlayer-$normalized-*.apk")
    if ($apks.Count -ne 4) { throw "Expected four ABI APKs, found $($apks.Count)." }
    $sumsPath = Join-Path $mirrorRoot 'SHA256SUMS'
    if (-not (Test-Path -LiteralPath $sumsPath)) { throw 'SHA256SUMS is missing.' }
    $sumLines = Get-Content -LiteralPath $sumsPath
    $normalizedSums = @()
    foreach ($apk in $apks) {
        $line = $sumLines | Where-Object { $_ -match ('\s(?:release-assets[/\\])?' + [regex]::Escape($apk.Name) + '$') } | Select-Object -First 1
        if (-not $line) { throw "No SHA256 entry for $($apk.Name)." }
        $expected = ($line -split '\s+')[0].ToLowerInvariant()
        $actual = (Get-FileHash -LiteralPath $apk.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($actual -ne $expected) { throw "SHA256 mismatch for $($apk.Name)." }
        $normalizedSums += "$expected  $($apk.Name)"
    }
    [System.IO.File]::WriteAllLines($sumsPath,$normalizedSums,[System.Text.UTF8Encoding]::new($false))
    # The mirror manifest must point to mirror-hosted APK assets.
    $notesPath = Join-Path $mirrorRoot 'release-notes.txt'
    [System.IO.File]::WriteAllText($notesPath,$releaseNotes,[System.Text.UTF8Encoding]::new($false))
    $manifestPath = Join-Path $mirrorRoot 'update-manifest.json'
    & py -3.12 (Join-Path $PSScriptRoot 'write_update_manifest.py') $normalized $ReleaseRepository $notesPath $sumsPath $manifestPath (Join-Path $mirrorRoot 'APK-SIZES.txt')
    if ($LASTEXITCODE -ne 0) { throw 'Could not generate the mirror update manifest.' }
    $assets = @($apks.FullName) + @($sumsPath,(Join-Path $mirrorRoot 'APK-SIZES.txt'),$manifestPath)
    & gh release create $tag @assets --repo $ReleaseRepository --title ([string]$primary.name) --notes-file $notesPath
    if ($LASTEXITCODE -ne 0) { throw "Could not publish $tag to $ReleaseRepository." }
    Write-Host "Mirrored $tag to $ReleaseRepository after SHA256 validation."
} finally {
    $resolved = (Resolve-Path -LiteralPath $mirrorRoot).Path
    $tempRoot = [IO.Path]::GetFullPath($env:TEMP).TrimEnd('\') + '\'
    if ($resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    } else {
        throw "Refusing to clean mirror staging outside TEMP: $resolved"
    }
}
