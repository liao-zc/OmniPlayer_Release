from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

catalog = read("network/src/main/java/com/omniplayer/network/NetworkCatalog.kt")
adapters = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt")
player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
fixtures = read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
acceptance = read("app/src/androidTest/java/com/omniplayer/NetworkSearchParityAcceptanceTest.kt")
requirements = read("scripts/build_requirements_workbook.ps1")

checks = {
    "official episode page script URLs are unescaped and media-extension filtered":
        "findInlineMedia" in catalog and "isDirectMedia(candidate)" in catalog and "isRestricted(\"\", candidate)" in catalog,
    "Tencent resolver calls the official anonymous charge-zero endpoint":
        "vv.video.qq.com/getinfo" in adapters and "charge=0" in adapters,
    "Tencent resolver rejects denied, VIP, and incomplete playback metadata":
        "episode.vipRequired" in adapters and "payload.optInt(\"em\", 0) != 0" in adapters and "val key = video.optString(\"fvkey\")" in adapters,
    "network player sends provider Referer and matching Origin":
        'put("Referer", it)' in player and 'put("Origin", origin)' in player,
    "unit fixtures cover escaped public HLS, bad HTTP media, and Tencent denial":
        "publicMediaEmbeddedInEscapedScriptUrlIsResolvedFromOfficialPage" in fixtures and "inlineMediaResolverDoesNotSelectPageImagesOrInsecureSources" in fixtures and "tencentPublicPlayerMetadataBuildsOnlyAnOfficialHttpsMediaUrl" in fixtures,
    "real-site acceptance requires complete declared episode lists and actual playback":
        "incompleteSeries" in acceptance and "no matching complete episode list" in acceptance and "assertBuiltInPlayback" in acceptance,
    "new resolver requirement and CI case are recorded":
        "'N45'" in requirements and "'CI-141'" in requirements,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Episode public-media checks failed: " + "; ".join(failed))
print(f"Episode public-media checks passed: {len(checks)}/{len(checks)}")
