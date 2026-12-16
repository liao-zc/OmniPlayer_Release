param()

$ErrorActionPreference = 'Stop'
try { $PSNativeCommandUseErrorActionPreference = $false } catch {}

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $root
& (Join-Path $PSScriptRoot 'configure_local_ci_environment.ps1') -RequireJava

$gradle = Join-Path $root 'gradlew.bat'
$gradleArguments = @(
    '--no-daemon',
    '--max-workers=1',
    '-Pkotlin.compiler.execution.strategy=in-process',
    '-Dorg.gradle.jvmargs=-Xms96m -Xmx1024m -Xss1m -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2 -XX:ReservedCodeCacheSize=128m -Dfile.encoding=UTF-8',
    'assembleDebug'
)
& $gradle @gradleArguments
if ($LASTEXITCODE -ne 0) { throw 'Debug APK compilation failed.' }

$versionLine = Select-String -Path (Join-Path $root 'app\build.gradle.kts') -Pattern 'versionName = "([0-9]+\.[0-9]+\.[0-9]+)"' | Select-Object -First 1
if (-not $versionLine) { throw 'Could not determine the app version for the APK output directory.' }
$version = [regex]::Match($versionLine.Line,'versionName = "([0-9]+\.[0-9]+\.[0-9]+)"').Groups[1].Value
$sourceApk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path -LiteralPath $sourceApk)) { throw "Gradle succeeded but the APK was not found: $sourceApk" }

$outputDirectory = Join-Path $root "dist\local-ci\v$version"
New-Item -ItemType Directory -Path $outputDirectory -Force | Out-Null
$outputApk = Join-Path $outputDirectory "OmniPlayer-$version-debug.apk"
Copy-Item -LiteralPath $sourceApk -Destination $outputApk -Force

$apksigner = Join-Path $env:ANDROID_HOME "build-tools\$env:ANDROID_BUILD_TOOLS_VERSION\apksigner.bat"
if (-not (Test-Path -LiteralPath $apksigner)) { throw "APK signer was not found: $apksigner" }
& $apksigner verify --verbose $outputApk
if ($LASTEXITCODE -ne 0) { throw 'The compiled APK signature verification failed.' }

$hash = (Get-FileHash -LiteralPath $outputApk -Algorithm SHA256).Hash.ToLowerInvariant()
[IO.File]::WriteAllText(
    (Join-Path $outputDirectory 'SHA256SUMS'),
    "$hash  $(Split-Path -Leaf $outputApk)`n",
    [Text.UTF8Encoding]::new($false)
)
Write-Host "APK: $outputApk"
Write-Host "SHA-256: $hash"
