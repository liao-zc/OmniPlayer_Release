#!/usr/bin/env python3
"""Guard the build-once, publish-twice release path."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
workflow = (ROOT / ".github/workflows/library.yml").read_text(encoding="utf-8")
mirror = (ROOT / "scripts/mirror_release.ps1").read_text(encoding="utf-8")
runner = (ROOT / "scripts/run_local_full_ci.ps1").read_text(encoding="utf-8")
local_runner = (ROOT / "scripts/ensure_local_release_runner.ps1").read_text(encoding="utf-8")
configurer = (ROOT / "scripts/configure_release_mirror_secret.ps1").read_text(encoding="utf-8")

checks = {
    "release notes are emitted as UTF-8 bytes across Windows shells": '0.5.12) NOTES="$(python3 -c \'import sys;sys.stdout.buffer.write(' in workflow and '.encode("utf-8"))\')" ;;' in workflow,
    "v0.5.17 release notes use UTF-8 and disclose per-episode playback failures": '0.5.17) NOTES="$(python3 -c' in workflow and '\\u6269\\u5c55\\u5b98\\u65b9\\u5267\\u96c6\\u5a92\\u4f53\\u5730\\u5740\\u89e3\\u6790' in workflow and '\\u672c\\u7248\\u4e0d\\u6807\\u8bb0\\u9010\\u96c6\\u64ad\\u653e\\u5168\\u901a\\u8fc7' in workflow,
    "v0.5.18 release notes use UTF-8 and describe player fixes": '0.5.18) NOTES="$(python3 -c' in workflow and '\\u4fee\\u590d MKV' in workflow and '\\u8bb0\\u4f4f\\u6bcf\\u4e2a' in workflow and 'versionName = "0.5.18"' in (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8"),
    "known live-site playback failure can be published without claiming the full CI passed": "publish_after_site_acceptance_failure" in workflow and "112 non-VIP episodes without public media URLs" in workflow and "1 resolved URL failed first-frame playback" in workflow and "does not mark per-episode playback as passed" in workflow,
    "offline-action local release workflow builds and mirrors all signed ABI packages": (ROOT / ".github/workflows/local-release.yml").exists() and "runs-on: [self-hosted, Windows, X64, omniplayer-release]" in (ROOT / ".github/workflows/local-release.yml").read_text(encoding="utf-8") and "OMNIPLAYER_RELEASE_TOKEN" in (ROOT / ".github/workflows/local-release.yml").read_text(encoding="utf-8") and "verify_apk_abi.py" in (ROOT / ".github/workflows/local-release.yml").read_text(encoding="utf-8"),
    "primary release uploads the built ABI APK set": 'gh release create "$TAG" release-assets/OmniPlayer-*.apk release-assets/SHA256SUMS release-assets/APK-SIZES.txt --repo "${GITHUB_REPOSITORY}"' in workflow,
    "mirror release reuses the same built ABI APK set": 'release-assets/OmniPlayer-*.apk release-assets/SHA256SUMS release-assets/APK-SIZES.txt --repo liao-zc/OmniPlayer_Release' in workflow,
    "mirror publishing is authenticated with its dedicated repository secret": "secrets.OMNIPLAYER_RELEASE_TOKEN" in workflow,
    "locally validated releases run the package workflow on the local Windows runner": 'fromJSON(\'["self-hosted","Windows","X64","omniplayer-release"]\')' in workflow and "ensure_local_release_runner.ps1" in runner,
    "local Windows builds reuse their installed Android SDK instead of downloading setup-android tools": "uses: android-actions/setup-android@v3\n        if: ${{ !inputs.local_build }}" in workflow and "Install Android SDK packages on local Windows" in workflow,
    "self-hosted Windows release steps use the installed Windows PowerShell": "shell: powershell" in workflow and "shell: pwsh" not in workflow,
    "local package workflow uses the installed Gradle instead of provisioning Gradle on Windows": "uses: gradle/actions/setup-gradle@v4" in workflow and "if: ${{ !inputs.local_build }}" in workflow.split("uses: gradle/actions/setup-gradle@v4", 1)[1].split("      - name:", 1)[0],
    "local runner exposes Git Bash for workflow run steps": "$env:PATH = \"$gitBashDirectory;$env:PATH\"" in local_runner and "Git\\bin" in local_runner,
    "release runner uses a dedicated clean checkout instead of a contaminated workspace": "working-directory: ${{ github.workspace }}/release-work" in workflow and "path: release-work" in workflow,
    "local release builds verify a locally seeded source checkout": "Verify local source matches the requested release commit" in workflow and "git clone --shared --branch $branch $repositoryRoot $seedCheckout" in local_runner and "Move-Item -LiteralPath $checkoutFull -Destination $staleCheckout" in local_runner and "HEAD^{tree}" in workflow and "GITHUB_SHA" in workflow,
    "runner status lookup safely matches the full runner name": "contains(.name" not in local_runner and "StartsWith(\"$runnerName`t\"" in local_runner,
    "local runner uses encrypted Actions signing secrets without exporting the key": "FMP_KEYSTORE_B64" in workflow and "WriteAllBytes($keystore" in workflow and "registration-token" in local_runner,
    "locally built packages are retained in the local runner workspace for pickup": "release-work/dist/v$VERSION" in workflow and "Join-Path $repositoryRoot 'dist'" in local_runner,
    "normal local release flow does not download APKs after publishing": "scripts/mirror_release.ps1 -Version $version" not in runner and "remote download" not in runner,
    "local runner failure stops release unless old remote mode is explicitly selected": "[switch]$RemoteBuild" in runner and "no remote APK was downloaded" in runner and "if ($RemoteBuild)" in runner,
    "already matching mirror assets bypass transfer": "already contains the same validated assets" in mirror and "sourceAsset.digest -ne $mirrorAsset.digest" in mirror,
    "mirror validates all six assets against the primary release": "foreach ($assetName in $expectedNames)" in mirror and "[long]$sourceAsset.size -ne [long]$mirrorAsset.size" in mirror,
    "release-pipeline regression check runs locally and in GitHub audit": "scripts/verify_release_pipeline.py" in runner and "python3 scripts/verify_release_pipeline.py" in workflow,
    "mirror secret setup reads a secure prompt and never saves the token locally": "Read-Host" in configurer and "-AsSecureString" in configurer and "gh secret set OMNIPLAYER_RELEASE_TOKEN" in configurer and "--body" not in configurer,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Release pipeline checks failed: " + "; ".join(failed))
print(f"Release pipeline checks passed: {len(checks)}/{len(checks)}")
