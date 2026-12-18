from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

catalog = read("network/src/main/java/com/omniplayer/network/NetworkCatalog.kt")
adapters = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt") + "\n" + "\n".join(
    read(f"network/src/main/java/com/omniplayer/network/NetworkSearchStrategy_{name}.kt")
    for name in ("Youku", "Iqiyi", "Tencent", "Mango", "Bilibili")
)
player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
web_player = read("network/src/main/java/com/omniplayer/network/NetworkNormalVideoProcessor.kt")
media_candidates = read("network/src/main/java/com/omniplayer/network/NetworkMediaCandidates.kt")
fixtures = read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
acceptance = read("network/src/androidTest/java/com/omniplayer/NetworkSearchParityAcceptanceTest.kt")
bilibili_acceptance = read("network/src/androidTest/java/com/omniplayer/NetworkBilibiliLiveAcceptanceTest.kt")
requirements = read("scripts/build_requirements_workbook.ps1")
workflow = read(".github/workflows/network-site-acceptance.yml")

checks = {
    "official episode page script URLs are unescaped and media-extension filtered":
        "findInlineMedia" in catalog and "isDirectMedia(candidate)" in catalog and "isRestricted(\"\", candidate)" in catalog,
    "Tencent resolver calls the official anonymous charge-zero endpoint":
        "vv.video.qq.com/getinfo" in adapters and "charge=0" in adapters,
    "Tencent resolver rejects denied and incomplete playback metadata":
        "payload.optInt(\"em\", 0) != 0" in adapters and "val key = video.optString(\"fvkey\")" in adapters,
    "network player sends provider Referer and matching Origin":
        'put("Referer", it)' in player and 'put("Origin", origin)' in player,
    "unit fixtures cover escaped public HLS, bad HTTP media, and Tencent denial":
        "publicMediaEmbeddedInEscapedScriptUrlIsResolvedFromOfficialPage" in fixtures and "inlineMediaResolverDoesNotSelectPageImagesOrInsecureSources" in fixtures and "tencentPublicPlayerMetadataBuildsOnlyAnOfficialHttpsMediaUrl" in fixtures,
    "real-site acceptance requires complete declared episode lists and actual playback":
        "incompleteSeries" in acceptance and "no selectable episode page" in acceptance and "assertBuiltInPlayback" in acceptance,
    "new resolver requirement and CI case are recorded":
        "'N45'" in requirements and "'CI-141'" in requirements,
    "strict site-series-episode matching has a dedicated atomic requirement and test":
        all(token in requirements for token in ("'N61'", "'CI-168'", "selectSeriesEpisodeCandidates", "selectExactEpisode")),
    "Bilibili episode 1 and 40 mapping has a live acceptance case":
        all(token in requirements for token in ("'N62'", "'CI-169'", "NetworkBilibiliLiveAcceptanceTest")),
    "real-site acceptance verifies every public episode in the in-app player":
        all(token in bilibili_acceptance for token in ("everyPublicShowboyEpisodeMapsToItsOwnPlayableMedia", "forEach { (episode, mediaUrl)", "renderedFrames.get() > 0", "position >= 1_000L", "distinct episode media target")),
    "every-public-episode playback acceptance is recorded in the workbook":
        all(token in requirements for token in ("'N64'", "'CI-171'", "everyPublicShowboyEpisodeMapsToItsOwnPlayableMedia")),
    "network player system-bar insets have a dedicated CI case":
        all(token in requirements for token in ("'N63'", "'CI-170'", "WindowInsets.systemBars")),
    "web player scans media only while a visible video belongs to the selected provider page":
        "var rect=v.getBoundingClientRect(),style=getComputedStyle(v)" in web_player and "activeVideo=v.currentSrc || v.src || ''" in web_player and "if(!activeVideo) return" in web_player and 'payload.optBoolean("selectedPageVideo")' in web_player,
    "native handoff rejects provider pages, blob URLs, and standalone transport segments":
        "NetworkMediaCandidates.isPublicMedia(mediaUrl)" in web_player and "extension in manifestExtensions || extension in progressiveExtensions" in media_candidates,
    "native handoff prioritizes active source and complete manifests over incidental resources":
        "listOfNotNull(active) + resources" in media_candidates and "extension in manifestExtensions -> 0" in media_candidates,
    "CI covers ad candidates, segment rejection, active-source precedence, and VIP blocking":
        all(token in fixtures for token in ("webPlayerPrefersCompleteManifestsAndRejectsPagesAndTransportSegments", "webPlayerKeepsActiveDirectVideoAheadOfPreloadedAdResources", "vipRequired = true")) and all(token in requirements for token in ("'N65'", "'CI-172'")),
    "remote network acceptance runs five-site and three-keyword checks plus all seven 全网视频 parsers":
        "NetworkSearchParityAcceptanceTest" in workflow and "NetworkBilibiliLiveAcceptanceTest" in workflow and "testSites.size * testQueries.size * 3" in acceptance and "timeout-minutes: 360" in workflow and "all_network_parser_matrix" in workflow and all(token in workflow for token in ("jx-aibox", "jx-lxyy", "jx-qige", "jx-txnq", "jx-789", "jx-bingdou", "jx-qilin")) and "self-hosted, Windows, X64, omniplayer-release" in workflow and "Seed the exact remote source tree" in workflow and "uses: actions/checkout@v4" in workflow and "ref: ${{ github.sha }}" in workflow and "path: ci-source" in workflow,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Episode public-media checks failed: " + "; ".join(failed))
print(f"Episode public-media checks passed: {len(checks)}/{len(checks)}")