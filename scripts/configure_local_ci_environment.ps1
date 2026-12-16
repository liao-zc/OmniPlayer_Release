param([switch]$ExportToGitHubActions, [switch]$RequireJava)

$ErrorActionPreference = 'Stop'

function Test-Java17([string]$JavaHome) {
    $java = Join-Path $JavaHome 'bin\java.exe'
    if (-not (Test-Path -LiteralPath $java)) { return $false }
    $process = New-Object System.Diagnostics.Process
    $process.StartInfo.FileName = $java
    $process.StartInfo.Arguments = '-version'
    $process.StartInfo.UseShellExecute = $false
    $process.StartInfo.RedirectStandardOutput = $true
    $process.StartInfo.RedirectStandardError = $true
    $process.StartInfo.CreateNoWindow = $true
    [void]$process.Start()
    $version = $process.StandardOutput.ReadToEnd() + $process.StandardError.ReadToEnd()
    $process.WaitForExit()
    return $process.ExitCode -eq 0 -and $version -match 'version "(1[7-9]|[2-9][0-9])\.'
}

$sdkCandidates = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk')) |
    Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Unique
$androidSdk = $sdkCandidates | Where-Object {
    (Test-Path -LiteralPath (Join-Path $_ 'platforms\android-35\android.jar')) -and
    (Test-Path -LiteralPath (Join-Path $_ 'platform-tools\adb.exe')) -and
    (Test-Path -LiteralPath (Join-Path $_ 'emulator\emulator.exe'))
} | Select-Object -First 1
if (-not $androidSdk) { throw 'Android SDK with platform 35, adb, and emulator was not found. Set ANDROID_HOME.' }

$buildTools = Get-ChildItem -LiteralPath (Join-Path $androidSdk 'build-tools') -Directory -ErrorAction SilentlyContinue |
    Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'aapt.exe') } |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (-not $buildTools -or [version]$buildTools.Name -lt [version]'35.0.0') {
    throw 'Android build-tools 35.0.0 or newer are required.'
}

$pythonCandidates = @($env:OMNI_PYTHON)
foreach ($commandName in @('python3.exe', 'python.exe')) {
    $command = Get-Command $commandName -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($command -and $command.Source -notlike '*\WindowsApps\*') { $pythonCandidates += $command.Source }
}
$pythonCandidates += Join-Path $env:TEMP 'omniplayer-python-runtime\python.exe'
$python = $pythonCandidates | Where-Object {
    $_ -and (Test-Path -LiteralPath $_) -and (& $_ --version 2>&1 | Out-String) -match 'Python 3\.(1[0-9]|[2-9][0-9])\.'
} | Select-Object -First 1
if (-not $python) { throw 'Python 3.10 or newer was not found. Set OMNI_PYTHON or install Python.' }

$bashCandidates = @($env:OMNI_BASH)
$bashCommand = Get-Command bash.exe -ErrorAction SilentlyContinue | Select-Object -First 1
if ($bashCommand) { $bashCandidates += $bashCommand.Source }
$gitCommand = Get-Command git.exe -ErrorAction SilentlyContinue | Select-Object -First 1
if ($gitCommand) {
    $gitRoot = Split-Path (Split-Path $gitCommand.Source -Parent) -Parent
    $bashCandidates += Join-Path $gitRoot 'bin\bash.exe'
}
$bash = $bashCandidates | Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
if (-not $bash) { throw 'Git Bash was not found. Install Git for Windows or set OMNI_BASH.' }

$javaCandidates = @($env:JAVA_HOME)
$javaCandidates += @(
    (Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'),
    (Join-Path $env:ProgramFiles 'Android Studio\jbr'),
    (Join-Path $env:ProgramFiles 'Android\jdk'),
    (Join-Path $env:LOCALAPPDATA 'Programs\Android Studio\jbr'),
    (Join-Path $env:LOCALAPPDATA 'OmniPlayer\tools\jdk-17')
)
$localToolRoot = Join-Path $env:LOCALAPPDATA 'OmniPlayer\tools'
if (Test-Path -LiteralPath $localToolRoot) {
    $javaCandidates += Get-ChildItem -LiteralPath $localToolRoot -Directory -Filter 'jdk*' -ErrorAction SilentlyContinue |
        ForEach-Object FullName
}
$userJdks = Join-Path $env:USERPROFILE '.jdks'
if (Test-Path -LiteralPath $userJdks) {
    $javaCandidates += Get-ChildItem -LiteralPath $userJdks -Directory -ErrorAction SilentlyContinue |
        ForEach-Object FullName
}
$programFilesX86 = [Environment]::GetEnvironmentVariable('ProgramFiles(x86)')
foreach ($root in @($env:ProgramFiles, $programFilesX86, (Join-Path $env:LOCALAPPDATA 'Programs'))) {
    if ($root -and (Test-Path -LiteralPath $root)) {
        $javaCandidates += Get-ChildItem -LiteralPath $root -Directory -Filter 'jdk*' -ErrorAction SilentlyContinue |
            ForEach-Object FullName
        $javaCandidates += Get-ChildItem -LiteralPath $root -Directory -Filter 'temurin-*' -ErrorAction SilentlyContinue |
            ForEach-Object FullName
    }
}
$javaHome = $javaCandidates | Where-Object { $_ -and (Test-Java17 $_) } | Select-Object -First 1
if ($RequireJava -and -not $javaHome) {
    throw 'JDK 17 or newer was not found. Set JAVA_HOME to a supported JDK; GitHub Actions jobs install it with setup-java.'
}

$env:ANDROID_HOME = $androidSdk
$env:ANDROID_SDK_ROOT = $androidSdk
$env:ANDROID_BUILD_TOOLS_VERSION = $buildTools.Name
$env:OMNI_PYTHON = $python
$env:OMNI_BASH = $bash
$env:GRADLE_EXE = '.\gradlew.bat'
if ($javaHome) { $env:JAVA_HOME = $javaHome }

$pathEntries = @(
    (Join-Path $androidSdk 'platform-tools'),
    (Join-Path $androidSdk 'emulator'),
    (Split-Path -Parent $bash),
    (Join-Path (Split-Path -Parent (Split-Path -Parent $bash)) 'usr\bin'),
    (Split-Path -Parent $python)
) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -Unique
$env:PATH = (($pathEntries -join ';') + ';' + $env:PATH)

if ($ExportToGitHubActions) {
    if (-not $env:GITHUB_ENV -or -not $env:GITHUB_PATH) { throw 'GitHub Actions environment export was requested outside a workflow job.' }
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    @(
        "ANDROID_HOME=$androidSdk",
        "ANDROID_SDK_ROOT=$androidSdk",
        "ANDROID_BUILD_TOOLS_VERSION=$($buildTools.Name)",
        "OMNI_PYTHON=$python",
        "OMNI_BASH=$bash",
        'GRADLE_EXE=.\gradlew.bat'
    ) | ForEach-Object { [IO.File]::AppendAllText($env:GITHUB_ENV, "$_`n", $utf8NoBom) }
    if ($javaHome) { [IO.File]::AppendAllText($env:GITHUB_ENV, "JAVA_HOME=$javaHome`n", $utf8NoBom) }
    $pathEntries | ForEach-Object { [IO.File]::AppendAllText($env:GITHUB_PATH, "$_`n", $utf8NoBom) }
}

Write-Host "Android SDK: $androidSdk (build-tools $($buildTools.Name))"
Write-Host "Python: $python"
Write-Host "Git Bash: $bash"
if ($javaHome) { Write-Host "Java: $javaHome" }
