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
profiles = re.findall(r'^\s*"([a-z0-9]+)" to generic\.copy\(', adapters, re.M)
assert set(profiles) == site_ids, f"Site adapter map mismatch: {profiles}"
for profile in re.findall(r'"([a-z0-9]+)" to generic\.copy\((.*?\n        )\)', adapters, re.S):
    site_id, body = profile
    for rule in ("searchCards", "titleSelectors", "posterSelectors", "detailTitleSelectors", "episodeSelectors", "mediaSelectors"):
        assert rule in body, f"{site_id} is missing its {rule} rule"
assert "fun fetchDetail" in catalog and "internal fun parseDetail" in catalog
assert "fun resolveEpisodeMedia" in catalog and "extractPublicMedia" in catalog
assert "NetworkDetailActivity::class.java" in home and "openDetail(video, resultSite, false)" in home
assert "NetworkCatalog.fetchDetail(site, video)" in detail and "NetworkMediaResolver.resolve(" in detail and "NetworkCatalog.resolveEpisodeMedia(site, episode)" in read("network/src/main/java/com/omniplayer/network/NetworkMediaResolver.kt")
assert "NetworkPlayerActivity.EXTRA_URL" in detail and "ExoPlayer" in player
assert "NetworkDetailActivity" in manifest
assert '".m3u8"' in catalog and '".mpd"' in catalog
assert "media3-exoplayer-hls" in gradle and "media3-exoplayer-dash" in gradle
assert "everyBuiltInSiteHasIndependentDetailEpisodeRules" in tests
for site_id in site_ids:
    assert f'"{site_id}" to ' in tests, f"Missing site-specific fixture for {site_id}"
assert "extractPublicMedia(site, fixture)" in tests
assert "customSiteUsesGenericEpisodeRules" in tests
assert "WebView" not in home and "eval(" not in catalog and "DRM" in catalog
search_adapters = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt")
assert all(token in search_adapters for token in ("search.youku.com/api/search", "mesh.if.iqiyi.com/portal/lw/search/homePage", "pbaccess.video.qq.com/trpc.videosearch", "mobileso.bz.mgtv.com/pc/search/v1", "api.bilibili.com/x/web-interface/search/all/v2", "search_type=media_bangumi", "parseBilibiliMediaSearch"))
assert "officialSearchAdaptersKeepSeriesTitlesDetailsAndEpisodeCounts" in tests
assert "bilibiliAvCollectionExpandsAllPagesUsingTheResolvedBvid" in read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
assert "bilibiliSearchReadsEpisodeCountFromAvCollectionTitle" in read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
assert "bilibiliUgcSeasonExpandsEveryNestedEpisodeAndBuildsPublicLinks" in read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
assert "fetchIqiyiEpisodes" in search_adapters and "episodeCollectionId" in catalog
assert '"mango" to ProviderAdapter(::mango, ::fetchMangoEpisodes)' in search_adapters
assert '"tencent" to ProviderAdapter(::tencent, ::fetchTencentEpisodes' in search_adapters
assert '"bilibili" to ProviderAdapter(::bilibili, ::fetchBilibiliEpisodes' in search_adapters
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
assert "siteIdForSearchUrl" in search_adapters and "val provider = NetworkSites.defaults.firstOrNull" in catalog
assert "mergeEpisodes" in catalog and "isNavigationText(title)" in catalog
assert "iqiyiEpisodeEndpointExpandsAllEpisodesAndDropsMoreControlRows" in tests
assert "iqiyiPaidEpisodesRemainInTheEpisodeListAndAreMarkedVip" in tests
assert "mangoInitialStateReturnsEveryEpisodePageAndMemberMarker" in tests
assert "mangoSearchResultKeepsSeriesIdAndPublicEpisodeLinksKeepVipRows" in tests
assert "bilibiliMultipartViewMetadataReturnsEveryPartLink" in tests
assert "standaloneMemberOnlySearchResultKeepsOfficialLinkForAppPrompt" in tests and "ensureSelectableEpisodes" in catalog
assert "vipMark" in search_adapters and "parseMangoEpisodeList" in search_adapters and "parseBilibiliEpisodes" in search_adapters
assert "__INITIAL_STATE__" in catalog and "partId" in catalog
assert "memberOnlyEpisodeRowsAreRetainedButLoginPagesAreFiltered" in tests
assert "youkuEpisodeTitlesWithChineseEpisodeSuffixesAreKept" in tests
assert "youkuSeasonAliasDoesNotHideEpisodesFromTheCanonicalSeriesTitle" in tests
assert "episode.vipRequired" in detail and "\\u4f1a\\u5458" in detail
assert ' VIP' in detail and "EXTRA_EPISODES" in detail and "EXTRA_CURRENT_EPISODE_ID" in detail
assert "NetworkEpisodeJson.encode(allEpisodes)" in detail
assert "LazyRow(" in player and "items(episodes" in player and "episode.vipRequired" in player
assert "currentEpisodeId" in player and "currentEpisodeId = episode.id" in player
assert "player.setMediaItem(MediaItem.fromUri(media))" in player and "\u9700\u8981\u4f1a\u5458" in player
assert "episodeMergeRemovesMoreRowsAndDuplicateUrls" in tests
assert "isOfficialSitePage" in catalog and "Intent(Intent.ACTION_VIEW" not in detail and "Intent.ACTION_VIEW" not in player
assert "officialPlaybackFallbackStaysOnSelectedProviderHost" in tests
assert "collectEpisodePages" in catalog and "episodeExpansionUrls" in catalog
assert "MAX_EPISODE_PAGES" in catalog and "MAX_EXPANSION_LINKS" in catalog
assert "followsMoreExpandAndAllLinksThenExtractsEpisodesFromEveryPage" in tests
assert "expansionLinksOnlyFollowNavigationToTheSameProvider" in tests
acceptance = read("app/src/androidTest/java/com/omniplayer/NetworkSearchParityAcceptanceTest.kt")
assert "incompleteSeries" in acceptance and "no matching complete episode list" in acceptance
assert "assertBuiltInPlayback" in acceptance and "onRenderedFirstFrame" in acceptance
assert "no public media URL for the in-app player" in acceptance
assert "officialFallback" not in acceptance and "hasOfficialFallback" not in acceptance
print(f"PASS: {len(site_ids)} preset sites, recursive episode expansion, VIP link retention/member prompts, non-VIP native playback acceptance and offline fixtures")
