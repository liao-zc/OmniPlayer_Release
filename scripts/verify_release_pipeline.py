#!/usr/bin/env python3
"""Guard the build-once, publish-twice release path."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
workflow = (ROOT / ".github/workflows/library.yml").read_text(encoding="utf-8")
refactor_workflow = (ROOT / ".github/workflows/refactor-regression.yml").read_text(encoding="utf-8")
docs_workflow = (ROOT / ".github/workflows/docs.yml").read_text(encoding="utf-8")
mirror = (ROOT / "scripts/mirror_release.ps1").read_text(encoding="utf-8")
runner = (ROOT / "scripts/run_local_full_ci.ps1").read_text(encoding="utf-8")
local_runner = (ROOT / "scripts/ensure_local_release_runner.ps1").read_text(encoding="utf-8")
local_release = (ROOT / ".github/workflows/local-release.yml").read_text(encoding="utf-8")
tag_release = (ROOT / ".github/workflows/android.yml").read_text(encoding="utf-8")
configurer = (ROOT / "scripts/configure_release_mirror_secret.ps1").read_text(encoding="utf-8")
notes_writer = (ROOT / "scripts/write_release_notes.py").read_text(encoding="utf-8")
app_gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
app_version = re.search(r'versionName = "([0-9]+\.[0-9]+\.[0-9]+)"', app_gradle).group(1)

checks = {
    "release workflow writes notes with a dedicated UTF-8 writer": 'scripts/write_release_notes.py "$VERSION" release-assets/release-notes.txt' in workflow and 'write_bytes(encoded)' in notes_writer and 'notes.encode("utf-8", errors="strict")' in notes_writer,
    "local release retains writer-generated notes rather than overwriting them with an undefined value": "write_release_notes.py $version" in local_release and "$notes" not in local_release,
    "manual Android release uses the validated version-specific UTF-8 notes": "workflow_dispatch:" in tag_release and "write_release_notes.py $version release-assets/release-notes.txt" in tag_release and "--notes-file release-assets/release-notes.txt" in tag_release,
    "current release notes match the app version and summarize these UI fixes": f'"{app_version}"' in notes_writer and r'\u5168\u7f51\u89c6\u9891\u5267\u96c6\u540d\u79f0' in notes_writer and r'\u6682\u505c' in notes_writer and f'versionName = "{app_version}"' in app_gradle,
    "known live-site playback failure can be published without claiming the full CI passed": "publish_after_site_acceptance_failure" in workflow and "112 non-VIP episodes without public media URLs" in workflow and "1 resolved URL failed first-frame playback" in workflow and "does not mark per-episode playback as passed" in workflow,
    "network-restricted runners can run offline CI while reporting provider acceptance as pending": "skip_live_site_acceptance" in workflow and "OMNI_SKIP_LIVE_SITE_ACCEPTANCE" in workflow and "45 website search/detail/episode comparisons and Bilibili live-season acceptance remain pending" in workflow and "External provider checks are unavailable" in runner,
    "offline-action local release workflow builds and mirrors all signed ABI packages": (ROOT / ".github/workflows/local-release.yml").exists() and "runs-on: [self-hosted, Windows, X64, omniplayer-release]" in (ROOT / ".github/workflows/local-release.yml").read_text(encoding="utf-8") and "OMNIPLAYER_RELEASE_TOKEN" in (ROOT / ".github/workflows/local-release.yml").read_text(encoding="utf-8") and "verify_apk_abi.py" in (ROOT / ".github/workflows/local-release.yml").read_text(encoding="utf-8"),
    "release notes reject unknown versions and validate UTF-8 Chinese text": "Chinese release notes are required" in notes_writer and "scripts/verify_release_notes.py" in workflow,
    "published release bodies are repaired through GitHub API and compared exactly": "--publish \"$VERSION\"" in workflow and "--method" in (ROOT / "scripts/verify_release_notes.py").read_text(encoding="utf-8") and "body != local" in (ROOT / "scripts/verify_release_notes.py").read_text(encoding="utf-8") and 'VERSION="$(sed -n' in workflow,
    "primary release reads the UTF-8 notes file without shell interpolation": '--notes-file release-assets/release-notes.txt' in workflow,
    "primary release uploads the built ABI APK set": 'gh release create "$TAG" release-assets/OmniPlayer-*.apk release-assets/SHA256SUMS release-assets/APK-SIZES.txt --repo "${GITHUB_REPOSITORY}"' in workflow,
    "mirror release reuses the same built ABI APK set": 'release-assets/OmniPlayer-*.apk release-assets/SHA256SUMS release-assets/APK-SIZES.txt --repo liao-zc/OmniPlayer_Release' in workflow,
    "mirror publishing is authenticated with its dedicated repository secret": "secrets.OMNIPLAYER_RELEASE_TOKEN" in workflow,
    "locally validated releases run the package workflow on the local Windows runner": 'fromJSON(\'["self-hosted","Windows","X64","omniplayer-release"]\')' in workflow and "ensure_local_release_runner.ps1" in runner,
    "local Windows builds reuse their installed Android SDK instead of downloading setup-android tools": "uses: android-actions/setup-android@v3\n        if: ${{ !inputs.local_build" in workflow and "Install Android SDK packages on local Windows" in workflow and "sdkmanager.bat" in workflow and "if: ${{ inputs.local_build && (inputs.publish_release || steps.ci_plan.outputs.run_android == 'true') }}" in workflow,
    "self-hosted Windows release steps bypass restrictive host PowerShell execution policy": "shell: powershell -ExecutionPolicy Bypass -File {0}" in workflow and "shell: pwsh" not in workflow,
    "release workflow uses the repository Gradle wrapper without fetching an unnecessary setup action": "uses: gradle/actions/setup-gradle@v4" not in workflow and "./gradlew --no-daemon" in workflow,
    "local runner exposes Git Bash for workflow run steps": "$env:PATH = \"$gitBashDirectory;$env:PATH\"" in local_runner and "Git\\bin" in local_runner,
    "hosted runners check out GitHub while local runners use the locally seeded verified source": "uses: actions/checkout@v4\n        if: ${{ !inputs.local_build || inputs.local_ci_passed }}" in workflow and "working-directory: ${{ format('{0}/release-work', github.workspace) }}" in workflow and "core.autocrlf=false clone --shared --branch omni-sync-main" in workflow and "git clone --shared --branch $branch $repositoryRoot $seedCheckout" in local_runner and "Verify local source matches the requested release commit" in workflow,
    "the release CI owns automatic feature validation without duplicate full push runs": "push:" not in refactor_workflow and "workflow_dispatch:" in refactor_workflow,
    "documentation checks do not start duplicate push jobs": "push:" not in docs_workflow and "workflow_dispatch:" in docs_workflow,
    "local release builds verify a locally seeded source checkout": "Verify local source matches the requested release commit" in workflow and "git clone --shared --branch $branch $repositoryRoot $seedCheckout" in local_runner and "Move-Item -LiteralPath $checkoutFull -Destination $staleCheckout" in local_runner and "HEAD^{tree}" in workflow and "GITHUB_SHA" in workflow,
    "runner status lookup safely matches the full runner name": "contains(.name" not in local_runner and "StartsWith(\"$runnerName`t\"" in local_runner,
    "local runner uses encrypted Actions signing secrets without exporting the key": "FMP_KEYSTORE_B64" in workflow and "WriteAllBytes($keystore" in workflow and "registration-token" in local_runner,
    "locally built packages are retained in the local runner workspace for pickup": "$GITHUB_WORKSPACE/dist/v$VERSION" in workflow and "Join-Path $repositoryRoot 'dist'" in local_runner,
    "normal local release flow does not download APKs after publishing": "scripts/mirror_release.ps1 -Version $version" not in runner and "remote download" not in runner,
    "local runner failure stops release unless old remote mode is explicitly selected": "[switch]$RemoteBuild" in runner and "no remote APK was downloaded" in runner and "if ($RemoteBuild)" in runner,
    "successful selected-CI PowerShell runner exits explicitly with code zero": "Write-Host 'LOCAL SELECTED CI PASSED.'" in runner and "if (-not $PublishRelease) { exit 0 }" in runner,
    "local CI can build and retain a versioned debug APK with a SHA-256 manifest": "[switch]$BuildApk" in runner and "build_local_apk.ps1" in runner and "assembleDebug" in (ROOT / "scripts/build_local_apk.ps1").read_text(encoding="utf-8") and 'dist\\local-ci\\v$version' in (ROOT / "scripts/build_local_apk.ps1").read_text(encoding="utf-8") and "Get-FileHash" in (ROOT / "scripts/build_local_apk.ps1").read_text(encoding="utf-8"),
    "already matching mirror assets bypass transfer": "already contains the same validated assets" in mirror and "sourceAsset.digest -ne $mirrorAsset.digest" in mirror,
    "mirror validates all six assets against the primary release": "foreach ($assetName in $expectedNames)" in mirror and "[long]$sourceAsset.size -ne [long]$mirrorAsset.size" in mirror,
    "release-pipeline regression check is part of the scoped CI plan": '"scripts/verify_release_pipeline.py"' in (ROOT / "scripts/ci_plan.py").read_text(encoding="utf-8") and "ci_plan.py checks" in workflow,
    "mirror secret setup reads a secure prompt and never saves the token locally": "Read-Host" in configurer and "-AsSecureString" in configurer and "gh secret set OMNIPLAYER_RELEASE_TOKEN" in configurer and "--body" not in configurer,
    "Windows CI reuses an already configured local Android Virtual Device": "& $emulator -list-avds" in workflow and "No Android Virtual Device is configured on the local runner." in workflow,
    "Windows CI stops stale Gradle daemons and caps emulator RAM": "gradlew.bat --stop" in workflow and "2048" in workflow,
    "local runner installs Java and Python and configures its Android SDK": "actions/setup-java@v5" in workflow and "actions/setup-python@v5" in workflow and "configure_local_ci_environment.ps1 -ExportToGitHubActions -RequireJava" in workflow,
    "Windows CI writes its report without the shared Python summarizer": "Write scoped Windows CI result to workflow summary" in workflow,
    "Windows CI reuses installed Android SDK packages and bounds sdkmanager memory": "Required Android SDK packages are already installed; skipping sdkmanager." in workflow and "-Xmx512m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC" in workflow and "$missing" in workflow,
    "Release APK builds constrain Gradle memory for this Windows runner": "-Xmx1024m" in workflow and "-Xss2m" in workflow and "-XX:+UseSerialGC" in workflow and "-XX:ActiveProcessorCount=1" in workflow and "--max-workers=1" in workflow and "-Pkotlin.compiler.execution.strategy=in-process" in workflow,
    "self-hosted Windows CI boots its configured emulator and runs the scoped local suite": "Start local Android 15 emulator on Windows runner" in workflow and "$avdName = $avds[0].Trim()" in workflow and "scripts/run_local_full_ci.ps1" in workflow and "scripts/run_android_regressions.sh" in runner,
    "hosted fixtures are feature-scoped and hosted emulator setup is skipped on the Windows runner": "steps.ci_plan.outputs.video_format_check == 'true'" in workflow and "contains(steps.ci_plan.outputs.ui_checks, 'scripts/verify_search_pages.py')" in workflow and "reactivecircus/android-emulator-runner@v2" in workflow and "steps.ci_plan.outputs.run_android == 'true'" in workflow,
    "Windows CI stops its emulator before building release APK variants": "Stop local Android emulator after Windows regression tests" in workflow and workflow.index("Stop local Android emulator after Windows regression tests") < workflow.index("Publish validated APK to GitHub Releases"),
    "full CI cleanup ignores an already-removed adb reverse rule without returning failure": "try { & adb reverse --remove tcp:18888 2>$null | Out-Null } catch { }" in runner and "$LASTEXITCODE = 0" in runner,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Release pipeline checks failed: " + "; ".join(failed))
print(f"Release pipeline checks passed: {len(checks)}/{len(checks)}")
