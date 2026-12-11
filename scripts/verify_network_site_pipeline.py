from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
read = lambda name: (ROOT / name).read_text(encoding="utf-8")
adapters = read("network/src/main/java/com/omniplayer/network/NetworkSiteAdapters.kt")
catalog = read("network/src/main/java/com/omniplayer/network/NetworkCatalog.kt")
detail = read("network/src/main/java/com/omniplayer/network/NetworkDetailActivity.kt")
home = read("network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt")
player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
manifest = read("network/src/main/AndroidManifest.xml")
tests = read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
gradle = read("network/build.gradle.kts")

site_ids = {"iqiyi", "tencent", "youku", "mango", "bilibili"}
strategy_sources = {
    site_id: read(f"network/src/main/java/com/omniplayer/network/NetworkSearchStrategy_{site_id.title()}.kt")
    for site_id in site_ids
}
site_sources = adapters + "\n" + "\n".join(strategy_sources.values())
profiles = re.findall(r'^\s*"([a-z0-9]+)" to NetworkSearchStrategy_[A-Za-z]+\.siteRules', adapters, re.M)
assert set(profiles) == site_ids, f"Site adapter map mismatch: {profiles}"
for site_id, body in strategy_sources.items():
    for rule in ("searchCards", "titleSelectors", "posterSelectors", "detailTitleSelectors", "episodeSelectors", "mediaSelectors"):
        assert rule in body, f"{site_id} is missing its {rule} rule"
assert "fun fetchDetail" in catalog and "internal fun parseDetail" in catalog
assert "fun resolveEpisodeMedia" in catalog and "extractPublicMedia" in catalog
assert "NetworkDetailActivity::class.java" in home and "openDetail(video, resultSite, false)" in home
assert "NetworkCatalog.fetchDetail(site, video)" in detail and "NetworkMediaResolver.resolve(" in detail
assert "fun resolveEpisodeMediaResult(site: NetworkSite, episode: NetworkEpisode)" in catalog
assert "policy.filterEpisodes(hydrationVideo, allEpisodes)" in catalog
assert "isBilibiliTransportChunkTitle(episode.title)" in site_sources
assert "NetworkCatalog.resolveEpisodeMediaResult(site, episode)" in read("network/src/main/java/com/omniplayer/network/NetworkNormalVideoProcessor.kt")
assert "NetworkPlayerActivity.EXTRA_URL" in detail and "ExoPlayer" in player
assert "NetworkDetailActivity" in manifest
assert '".m3u8"' in catalog and '".mpd"' in catalog
assert "media3-exoplayer-hls" in gradle and "media3-exoplayer-dash" in gradle
assert "everyBuiltInSiteHasIndependentDetailEpisodeRules" in tests
for site_id in site_ids:
    assert f'"{site_id}" to ' in tests, f"Missing site-specific fixture for {site_id}"
assert "extractPublicMedia(site, fixture)" in tests
assert "customSiteUsesGenericEpisodeRules" in tests
assert "WebView" not in home and "fun isLoginOrDownload" in catalog and "setDrmConfiguration(drm)" in player
search_adapters = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt") + "\n" + "\n".join(
    read(f"network/src/main/java/com/omniplayer/network/NetworkSearchStrategy_{name}.kt")
    for name in ("Youku", "Iqiyi", "Tencent", "Mango", "Bilibili")
)
assert all(token in search_adapters for token in ("search.youku.com/api/search", "mesh.if.iqiyi.com/portal/lw/search/homePage", "pbaccess.video.qq.com/trpc.videosearch", "mobileso.bz.mgtv.com/pc/search/v1", "api.bilibili.com/x/web-interface/search/all/v2", "search_type=media_bangumi", "parseBilibiliMediaSearch"))
assert "officialSearchAdaptersKeepSeriesTitlesDetailsAndEpisodeCounts" in tests
assert "bilibiliAvCollectionExpandsAllPagesUsingTheResolvedBvid" in read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
assert "bilibiliSearchDoesNotInferEpisodeCountFromAvTitle" in read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
assert "bilibiliUgcSeasonExpandsEveryNestedEpisodeAndBuildsPublicLinks" in read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
assert "fetchIqiyiEpisodes" in search_adapters and "episodeCollectionId" in catalog
for site_id in ("youku", "iqiyi", "tencent", "mango", "bilibili"):
    strategy = site_id.title()
    assert f'"{site_id}" -> NetworkSearchStrategy_{strategy}.searchPage(query, page)' in search_adapters
assert '"tencent" to ProviderAdapter({ query -> NetworkSearchStrategy_Tencent.searchPage(query, 1).videos }' in search_adapters and "fetchTencentEpisodes(video)" in search_adapters
assert '"mango" to ProviderAdapter({ query -> NetworkSearchStrategy_Mango.searchPage(query, 1).videos }' in search_adapters and "fetchMangoEpisodes(video)" in search_adapters
assert '"bilibili" to ProviderAdapter({ query -> NetworkSearchStrategy_Bilibili.searchPage(query, 1).videos }' in search_adapters and "fetchBilibiliEpisodes(video)" in search_adapters
assert "fetchYoukuEpisodes" in search_adapters and "https://v.youku.com/v_show/" in search_adapters and "search_video/q_$query" not in search_adapters
assert "parseYoukuEpisodeScript" in search_adapters and "parseYoukuEpisodeHydration" in search_adapters
assert "resolveYoukuPublicMedia" in search_adapters and "parseYoukuUpsMedia" in search_adapters
assert "resolveBilibiliPublicMedia" in search_adapters and "parseBilibiliPublicMedia" in search_adapters
assert "bilibiliPublicPlaybackAcceptsOnlyCompleteSingleFileResponses" in tests
assert "ups.youku.com/ups/get.json" in search_adapters and "if (data.has(\"error\")) return \"\"" in search_adapters
assert "youkuPublicUpsResponseProvidesDirectPlaybackOnlyWhenItIsPublicAndComplete" in tests
assert "youkuPlaybackResolverRejectsProviderDenialsAndMultiPartGuesses" in tests
assert "youkuExpandedSeriesHydrationFiltersNavigationAndOtherShows" in tests
assert "youkuInitialDataAssignmentIsParsedBeforeFollowingPageScripts" in tests
assert "parseIqiyiEpisodes" in search_adapters and "pcw-api.iqiyi.com/albums/album/avlistinfo" in search_adapters
assert "siteIdForSearchUrl" in search_adapters and "val resultProvider = NetworkSites.defaults.firstOrNull" in catalog
assert "mergeEpisodes" in catalog and "isNavigationText(title)" in catalog
assert "iqiyiEpisodeEndpointExpandsAllEpisodesAndDropsMoreControlRows" in tests
assert "bilibiliMultipartViewMetadataReturnsEveryPartLink" in tests
assert "parseMangoEpisodeList" in search_adapters and "parseMangoEpisodeList" in search_adapters and "parseBilibiliEpisodes" in search_adapters
assert "__INITIAL_STATE__" in catalog and "partId" in site_sources
assert "youkuEpisodeTitlesWithChineseEpisodeSuffixesAreKept" in tests
assert "youkuSeasonAliasDoesNotHideEpisodesFromTheCanonicalSeriesTitle" in tests
assert "NetworkEpisodeJson.encode(allEpisodes)" in detail
assert "LazyRow(" in player and "items(episodes" in player
assert "currentEpisodeId" in player and "currentEpisodeId = episode.id" in player
assert "player.setMediaItem(buildNetworkMediaItem(uri, rawUrl, requestHeaders))" in player and "setMediaItem(buildNetworkMediaItem(" in player
resolver = read("network/src/main/java/com/omniplayer/network/NetworkMediaResolver.kt")
assert "NetworkNormalVideoProcessor.processNormalVideo(context, site, episode, seriesTitle)" in resolver
assert "playbackGateMessage" in player
assert "episodeMergeRemovesMoreRowsAndDuplicateUrls" in tests
assert "isOfficialSitePage" in catalog and "Intent(Intent.ACTION_VIEW" not in detail and "Intent.ACTION_VIEW" not in player
assert "officialPlaybackFallbackStaysOnSelectedProviderHost" in tests
assert "collectEpisodePages" in catalog and "episodeExpansionUrls" in catalog
assert "MAX_EPISODE_PAGES" in catalog and "MAX_EXPANSION_LINKS" in catalog
assert "followsMoreExpandAndAllLinksThenExtractsEpisodesFromEveryPage" in tests
assert "expansionLinksOnlyFollowNavigationToTheSameProvider" in tests
media_candidates = read("network/src/main/java/com/omniplayer/network/NetworkMediaCandidates.kt")
assert "selectCapturedParserMedia" in media_candidates
assert "playingParserFrameCanPromoteItsCapturedMediaWhenDomIsCrossOrigin" in tests
web_player = read("network/src/main/java/com/omniplayer/network/NetworkNormalVideoProcessor.kt")
assert "parser-frame-media-captured" in web_player
assert web_player.index("evaluateJavascript(MEDIA_SCAN_SCRIPT") < web_player.index("evaluateJavascript(SILENCE_MEDIA_SCRIPT")
assert 'ifBlank { value.optString("videoTitle") }' in search_adapters
assert "youkuHydrationUsesSelectedEpisodeMetadataWhenDetailHasNoEpisodeArray" in tests
acceptance = read("app/src/androidTest/java/com/omniplayer/NetworkSearchParityAcceptanceTest.kt")
assert "incompleteSeries" in acceptance and "no selectable episode page" in acceptance
assert "assertBuiltInPlayback" in acceptance and "onRenderedFirstFrame" in acceptance
assert "detail.accessRestriction" in acceptance and "episodes still use the shared playback pipeline" in acceptance
assert "val episodesToVerify = if (verifyEveryEpisode) candidateDetail.episodes else {" in acceptance
assert "listOfNotNull(candidateDetail.episodes.firstOrNull())" in acceptance
assert "candidateDetail.episodes.firstOrNull { !it.vipRequired }" not in acceptance
assert "if (site.id in playableSites)" not in acceptance
assert "built-in player did not render a video frame" in acceptance and "built-in player position did not advance" in acceptance
assert "officialFallback" not in acceptance and "hasOfficialFallback" not in acceptance
