param([Parameter(Mandatory=$true)][string]$Path)
$ErrorActionPreference = 'Stop'
$repository = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$fullPath = (Resolve-Path (Join-Path $repository $Path)).Path
if (-not $fullPath.StartsWith($repository, [StringComparison]::OrdinalIgnoreCase)) { throw 'Filter input must remain inside the repository.' }
$bytes = [IO.File]::ReadAllBytes($fullPath)
[Console]::OpenStandardOutput().Write($bytes, 0, $bytes.Length)