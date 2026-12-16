#!/usr/bin/env python3
"""Static regression checks for private-main and public-fallback releases."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
updater = (ROOT / "core/src/main/java/com/omniplayer/core/update/AppUpdater.kt").read_text(encoding="utf-8")
readme = (ROOT / "README.md").read_text(encoding="utf-8")
mirror = (ROOT / "scripts/mirror_release.ps1").read_text(encoding="utf-8")
checks = {
    "main static manifest precedes public mirror manifest": 'MANIFEST_API' in updater and 'MANIFEST_FALLBACK' in updater and 'for (manifestUrl in listOf(MANIFEST_API, MANIFEST_FALLBACK))' in updater,
    "REST endpoints remain legacy compatibility fallback": 'private const val API = "https://api.github.com/repos/liao-zc/OmniPlayer/releases/latest"' in updater and 'private const val FALLBACK_API = "https://api.github.com/repos/liao-zc/OmniPlayer_Release/releases/latest"' in updater and 'for (api in listOf(API, FALLBACK_API))' in updater,
    "API rate-limit response stores reset timestamp": 'X-RateLimit-Reset' in updater and 'API_RATE_LIMIT_UNTIL' in updater,
    "device ABI and checksums come from manifest parser": 'Build.SUPPORTED_ABIS.toList()' in updater and 'supportedAbis.firstNotNullOfOrNull' in (ROOT / "core/src/main/java/com/omniplayer/core/update/UpdateManifestParser.kt").read_text(encoding="utf-8") and 'sha256' in (ROOT / "core/src/main/java/com/omniplayer/core/update/UpdateManifestParser.kt").read_text(encoding="utf-8"),
    "main README identifies the public mirror": 'https://github.com/liao-zc/OmniPlayer_Release/releases' in readme,
    "release mirroring validates all ABI packages before publishing": '$apks.Count -ne 4' in mirror and 'SHA256 mismatch' in mirror,
    "release mirroring creates mirror-specific manifest asset": "write_update_manifest.py') $normalized $ReleaseRepository" in mirror and "'update-manifest.json'" in mirror,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + label)
failed = [label for label, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Fallback release checks failed: " + "; ".join(failed))
print(f"Fallback release checks passed: {len(checks)}/{len(checks)}")
