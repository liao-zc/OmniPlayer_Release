"""Static wiring checks for the 54 live website search acceptance cases."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8-sig")
sites = read("network/src/main/java/com/omniplayer/network/NetworkSites.kt")
sites_config = read("network/src/main/assets/features/network/sites.json")
catalog = read("network/src/main/java/com/omniplayer/network/NetworkCatalog.kt")
adapters = read("network/src/main/java/com/omniplayer/network/NetworkSiteAdapters.kt")
search = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt") + "\n" + "\n".join(
    read(f"network/src/main/java/com/omniplayer/network/NetworkSearchStrategy_{name}.kt")
    for name in ("Youku", "Iqiyi", "Tencent", "Mango", "Bilibili")
)
renderer = read("network/src/main/java/com/omniplayer/network/NetworkMangoSearchRenderer.kt")
home = read("network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt")
test = read("network/src/androidTest/java/com/omniplayer/NetworkSearchParityAcceptanceTest.kt")
workbook = read("scripts/build_requirements_workbook.ps1")
workflow = read(".github/workflows/library.yml")
local_ci = read("scripts/run_local_full_ci.ps1")
android_runner = read("scripts/run_android_regressions.sh")
network_workflow = read(".github/workflows/network-site-acceptance.yml")
cloud_workflow = read(".github/workflows/network-cloud-parity.yml")
ci_plan = read("scripts/ci_plan.py")

ids = re.findall(r'NetworkSite\("([a-z0-9]+)"', sites.split("fun load(context", 1)[0])
expected = {"youku", "iqiyi", "tencent", "mango", "bilibili", "wsyzy"}
assert set(ids) == expected, f"Preset site set mismatch: {ids}"
assert '.sortedByDescending { it.defaultSelected }' in sites and '"id": "wsyzy"' in sites_config and '"defaultSelected": true' in sites_config, "wsyzy default site is not sorted first from the bundled catalog"
assert 'it.id == "1905" || it.id == "ixigua"' in sites, "Old saved site entries are not migrated out"
for endpoint in (
    "search.youku.com/api/search", "mesh.if.iqiyi.com/portal/lw/search/homePage",
    "pbaccess.video.qq.com/trpc.videosearch.mobile_search.MultiTerminalSearch/MbSearch",
    "mobileso.bz.mgtv.com/pc/search/v1", "api.bilibili.com/x/web-interface/search/all/v2",
):
    assert endpoint in search, f"Missing official search source: {endpoint}"
assert "titleDTO" in search and "displayName" in search and "episodeTotal" in search
assert "videoinfos" in search and "episodeInfoList" in search and "componentMap" in search
assert "fun fetch(site: NetworkSite, pageUrl: String)" in catalog
assert "NetworkSiteSearchAdapters.fetchSearchPage(site, query, page)" in catalog
assert "providerPage.hasNext" in catalog and "hasNextSearchPage" in search
assert "NetworkSearchAcceptance.fetchPage(this@NetworkHomeActivity, target, url)" in home
assert "nextSearchPageUrl.ifBlank { site.searchUrl(query, currentSearchPage + 1) }" in home
assert "searchRequestTracker.isCurrent(request)" in home
assert "class NetworkOfficialSearchRenderer" in renderer and "document.querySelectorAll('a[href]')" in renderer and "return {title:" in renderer
assert "alpha = 0f" in renderer and "onCreateWindow" in renderer and "isUserGesture: Boolean, resultMsg" in renderer
assert "shouldOverrideUrlLoading" in renderer and "request?.url?.toString()?.let { !NetworkCatalog.isOfficialSitePage(site, it) } ?: false" in renderer
assert "WebView" not in home, "Search cards must remain app-native"
assert 'getString("networkQueries")' in test and 'getString("networkCollectionQueries")' in test
assert 'getString("movieCatalogQuery")' in test and 'getString("movieCatalogExpectedTitle")' in test
assert '"少年包青天"' not in test and '"我是歌手"' not in test and '"中国好声音"' not in test and '"蜘蛛侠"' not in test
assert all(token in android_runner for token in ("networkQueries=", "networkCollectionQueries=", "movieCatalogQuery=", "movieCatalogExpectedTitle="))
assert all(token in network_workflow for token in ("networkQueries", "networkCollectionQueries", "configuredCatalogResultPlaysInTheSharedNativePlayer"))
assert all(token in cloud_workflow for token in ("networkQueries", "networkCollectionQueries", "configuredCatalogResultPlaysInTheSharedNativePlayer"))
assert "NetworkSearchAcceptance.fetch(activity!!, site, searchUrl)" in test
assert "siteIdForSearchUrl" in search
assert "it.siteId == site.id || it.searchSiteId == site.id" in test
assert "candidate.siteId.ifBlank { site.id }" in test
assert "detail.episodes.isNotEmpty()" in test
assert "NetworkOfficialSearchPolicy.selectResults(site, nativeVideos, rendered?.videos.orEmpty())" in renderer
assert "NetworkOfficialSearchPolicy.parseDurationSeconds(optString(\"durationText\"))" in renderer
assert "durationText: durationText" in renderer
assert "NetworkOfficialSearchPolicy.isMetadataOnlyTitle(video.title)" in renderer
assert "contains(normalizedQuery)" not in renderer
assert "incompleteSeries" in test and "no selectable episode page" in test
assert "inspectedCandidates.firstOrNull" in test
assert re.search(
    r"candidate\.episodeCount == 0 &&\s+detail\.episodes\.singleOrNull\(\)\?\.pageUrl == candidate\.url",
    test,
), "One-off clip fallback must require the single episode to be the candidate page itself"
assert "expectedCount == 0 || detail.episodes.size >= expectedCount" in test and "effectiveCountMatches" in test
assert "assertBuiltInPlayback" in test and "onRenderedFirstFrame" in test
assert "it.pageUrl.startsWith(\"https://\")" in test
assert "completed == testSites.size * testQueries.size * 3" in test
assert "expectedPairs - detailedPairs" in test and "filterNot(playableSites::contains)" in test
assert "maxWithOrNull(" in test and "completeEpisodeLists.asSequence()" in test
assert 'getString("networkQueries")' in test and 'getString("networkCollectionQueries")' in test
assert 'getString("movieCatalogQuery")' in test and 'getString("movieCatalogExpectedTitle")' in test
assert "pairFailures.isEmpty() && playbackFailures.isEmpty()" in test
assert "Every provider/query pair must return matching results" in test
assert "one public episode per provider" in test
assert "officialFallback" not in test and "hasOfficialFallback" not in test
assert "CI-113" in workbook and "Add-RequirementRow 'N38'" in workbook
assert '"network":' in ci_plan and "scripts/verify_network_search_parity.py" in ci_plan
assert "ci_plan.py" in local_ci and "ci_plan.py checks" in workflow

site_block = workbook.split("$paritySites = @(", 1)[1].split("\n)", 1)[0]
query_block = workbook.split("$parityQueries = @(", 1)[1].split("\n$parityChecks", 1)[0]
check_block = workbook.split("$parityChecks = @(", 1)[1].split("\n)", 1)[0]
site_count = len(re.findall(r"Id='[a-z0-9]+'", site_block))
query_count = len(re.findall(r"\(U ", query_block))
check_count = len(re.findall(r"^    \(U ", check_block, re.M))
assert (site_count, query_count, check_count) == (6, 3, 3), (site_count, query_count, check_count)
assert site_count * query_count * check_count == 54
assert 'val testSites = sites.filter { selectedSite.isBlank() || it.id == selectedSite }' in test
print("PASS: six site presets cover six sites x three phrases x three comparisons = 54 instrumented checks")
