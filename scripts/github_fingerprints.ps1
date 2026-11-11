function Get-GitHubChangedPaths {
    param(
        [Parameter(Mandatory = $true)][string]$BaseCommit,
        [Parameter(Mandatory = $true)][string]$HeadCommit
    )

    $comparisonJson = gh api "repos/$env:GITHUB_REPOSITORY/compare/$BaseCommit...$HeadCommit"
    if ($LASTEXITCODE -ne 0) {
        throw "GitHub could not compare source fingerprints $BaseCommit and $HeadCommit."
    }

    $comparison = $comparisonJson | ConvertFrom-Json
    if ($comparison.status -notin @('ahead', 'identical')) {
        throw "GitHub returned an unexpected comparison state '$($comparison.status)' for the source fingerprints."
    }

    return @($comparison.files | ForEach-Object filename)
}
