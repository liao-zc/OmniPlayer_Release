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
$existing = & gh release view $tag --repo $ReleaseRepository --json tagName 2>$null
if ($LASTEXITCODE -eq 0) { throw "$ReleaseRepository already has $tag; refusing to overwrite a published release." }
$primary = & gh release view $tag --repo $SourceRepository --json name,body,isDraft,isPrerelease | ConvertFrom-Json
if ($LASTEXITCODE -ne 0) { throw "Could not read $tag from $SourceRepository." }
if ($primary.isDraft -or $primary.isPrerelease) { throw "Only a published stable release can be mirrored: $tag" }
$mirrorRoot = Join-Path $env:TEMP ("OmniPlayer-release-mirror-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $mirrorRoot | Out-Null
try {
    $patterns = @('OmniPlayer-' + $normalized + '-*.apk','SHA256SUMS','APK-SIZES.txt')
    $downloadArgs = @('release','download',$tag,'--repo',$SourceRepository,'--dir',$mirrorRoot)
    foreach ($pattern in $patterns) { $downloadArgs += @('--pattern',$pattern) }
    & gh @downloadArgs
    if ($LASTEXITCODE -ne 0) { throw "Could not download release assets from $SourceRepository." }
    $apks = @(Get-ChildItem -LiteralPath $mirrorRoot -Filter "OmniPlayer-$normalized-*.apk")
    if ($apks.Count -ne 4) { throw "Expected four ABI APKs, found $($apks.Count)." }
    $sumsPath = Join-Path $mirrorRoot 'SHA256SUMS'
    if (-not (Test-Path -LiteralPath $sumsPath)) { throw 'SHA256SUMS is missing.' }
    $sumLines = Get-Content -LiteralPath $sumsPath
    foreach ($apk in $apks) {
        $line = $sumLines | Where-Object { $_ -match ('\s' + [regex]::Escape($apk.Name) + '$') } | Select-Object -First 1
        if (-not $line) { throw "No SHA256 entry for $($apk.Name)." }
        $expected = ($line -split '\s+')[0].ToLowerInvariant()
        $actual = (Get-FileHash -LiteralPath $apk.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($actual -ne $expected) { throw "SHA256 mismatch for $($apk.Name)." }
    }
    $notesPath = Join-Path $mirrorRoot 'release-notes.txt'
    [System.IO.File]::WriteAllText($notesPath,[string]$primary.body,[System.Text.UTF8Encoding]::new($false))
    $assets = @($apks.FullName) + @($sumsPath,(Join-Path $mirrorRoot 'APK-SIZES.txt'))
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
