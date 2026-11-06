#!/usr/bin/env python3
"""Static regression checks for private-main and public-fallback releases."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
updater = (ROOT / "core/src/main/java/com/omniplayer/core/update/AppUpdater.kt").read_text(encoding="utf-8")
readme = (ROOT / "README.md").read_text(encoding="utf-8")
mirror = (ROOT / "scripts/mirror_release.ps1").read_text(encoding="utf-8")
checks = {
    "private-capable main repository is checked first": 'private const val API = "https://api.github.com/repos/liao-zc/OmniPlayer/releases/latest"' in updater and 'for (api in listOf(API, FALLBACK_API))' in updater,
    "public release-only repository is the fallback": 'private const val FALLBACK_API = "https://api.github.com/repos/liao-zc/OmniPlayer_Release/releases/latest"' in updater,
    "HTTP client errors advance directly to fallback": 'code in 400..499 || attempt == 2' in updater,
    "transient failures retry and then advance to fallback": 'if (attempt == 2) break' in updater and 'lastError = endpointError' in updater,
    "release lookup uses the first reachable release response": 'if (fetchedJson != null) break' in updater and 'val releaseJson = fetchedJson ?: throw IOException' in updater,
    "device ABI chooses a matching APK": 'Build.SUPPORTED_ABIS.toList()' in updater and 'contains(abi, true)' in updater,
    "release notes and published digest reach the update model": 'releaseJson.optString("body").trim()' in updater and 'chosen.optString("digest")' in updater,
    "main README identifies the public mirror": 'https://github.com/liao-zc/OmniPlayer_Release/releases' in readme,
    "release mirroring validates all ABI packages before publishing": '$apks.Count -ne 4' in mirror and 'SHA256 mismatch' in mirror,
    "release mirroring leaves the primary repository checksum asset untouched": 'gh release upload $tag $sumsPath --repo $SourceRepository' not in mirror and "Publish the matching manifest only to the mirror" in mirror,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + label)
failed = [label for label, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Fallback release checks failed: " + "; ".join(failed))
print(f"Fallback release checks passed: {len(checks)}/{len(checks)}")
