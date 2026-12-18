"""Regression checks for magnet settings and Bilibili playback behavior."""
from pathlib import Path
import re
ROOT = Path(__file__).resolve().parents[1]
def read(path):
    return (ROOT / path).read_bytes().decode("utf-8", errors="strict")
settings = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), read("magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt"))
adapter = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt")
search_strategy = read("network/src/main/java/com/omniplayer/network/NetworkSearchStrategy_Bilibili.kt")
catalog = read("network/src/main/java/com/omniplayer/network/NetworkCatalog.kt")
tests = read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
layout = read("network/src/main/res/layout/network_player_view.xml")
live = read("network/src/androidTest/java/com/omniplayer/NetworkBilibiliLiveAcceptanceTest.kt")
site_workflow = read(".github/workflows/network-site-acceptance.yml")
cloud_workflow = read(".github/workflows/network-cloud-parity.yml")
home = read("network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt")
detail = read("network/src/main/java/com/omniplayer/network/NetworkDetailActivity.kt")
resolver = read("network/src/main/java/com/omniplayer/network/NetworkMediaResolver.kt")
web_player = read("network/src/main/java/com/omniplayer/network/NetworkNormalVideoProcessor.kt")
network_player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
settings_screen = read("network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt")
ui_test = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), read("app/src/androidTest/java/com/omniplayer/MagnetSettingsEncodingTest.kt"))
network_ui_test = read("network/src/androidTest/java/com/omniplayer/NetworkPlaybackUiTest.kt")
for label, source in (("settings",settings),("adapter",adapter),("player",player),("instrumentation",ui_test)):
    if "\ufffd" in source or re.search(r'"[^"\n]*\?{2,}[^"\n]*"', source):
        raise SystemExit("Unreadable replacement text in " + label)
search_sources = adapter + "\n" + "\n".join(
    read(f"network/src/main/java/com/omniplayer/network/NetworkSearchStrategy_{name}.kt")
    for name in ("Youku", "Iqiyi", "Tencent", "Mango", "Bilibili")
)
checks = {
    "magnet engine labels and actions are readable": all(s in settings for s in ("\u641c\u7d22\u5f15\u64ce\u7ba1\u7406", "\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce", "\u7f16\u8f91\u641c\u7d22\u5f15\u64ce", "\u7f51\u7ad9\u5730\u5740", "\u641c\u7d22\u5730\u5740\u6a21\u677f", "\u4fdd\u5b58", "\u53d6\u6d88")) and all(s in ui_test for s in ("\u540d\u79f0", "\u7f51\u7ad9\u5730\u5740", "\u4fdd\u5b58", "\u53d6\u6d88")),
    "Bilibili media search endpoint fallback parses season results": "search_type=media_bangumi" in search_strategy and "parseBilibiliMediaSearch" in adapter and "bilibiliMediaSearchEndpointReturnsSeasonAndPreviewEpisodeMetadata" in tests,
    "Bilibili AV collection expands all page URLs": 'it.url.contains("/video/av", true)' in live and "bilibiliAvCollectionExpandsAllPagesUsingTheResolvedBvid" in tests,
    "Bilibili UGC season sections expand into unique episode links": "visitSections(data.opt(\"ugc_season\"))" in search_sources and "bilibiliUgcSeasonExpandsEveryNestedEpisodeAndBuildsPublicLinks" in tests,
    "Bilibili search never infers a complete episode list from a title claim": "bilibiliSearchDoesNotInferEpisodeCountFromAvTitle" in tests and "val episodeCount = sequenceOf(row, media)" in search_strategy and "?: 0\n                val id" in search_strategy,
    "Bilibili navigation labels are filtered": all(s in search_sources for s in (r"\u66f4\u591a", r"\u5168\u90e8", r"\u5c55\u5f00", r"\u67e5\u770b\u5168\u90e8", r"\u4e0b\u4e00\u9875", r"\u4e0a\u4e00\u9875")) and "bilibiliEpisodeCollectionFiltersNavigationLabelsWithoutDroppingEpisodes" in tests,
    "season parser includes nested episode sections": "bilibiliSeasonEpisodeRows" in search_sources and "bilibiliSeasonEpisodesIncludeNestedSpecialSectionsWithoutNavigationRows" in tests,
    "episode URL resolver feeds Media3 inside the app": (
        "playbackPolicy.resolveProviderMedia(playbackEpisode, resolvedPageUrl, document)" in catalog
        and "resolvePublicMedia" in search_sources
        and "NetworkMediaResolver.resolve(" in read("network/src/main/java/com/omniplayer/network/NetworkDetailActivity.kt")
        and "player.setMediaItem(buildNetworkMediaItem(uri, rawUrl, requestHeaders))" in player
        and "networkMediaMimeType(sourceUrl).orEmpty()" in player
    ),
    "Media3 player uses rotation-aware TextureView": 'app:surface_type="texture_view"' in layout and "RESIZE_MODE_FIT" in player,
    "network home settings opens the network settings feature": "NetworkSettingsActivity::class.java" in home and '"section", "magnet"' not in home,
    "script and parser preferences live behind a network settings subpage": all(token in settings_screen for token in ("showScriptParseSettings", "parse-actions", "if (!showScriptParseSettings) Text(folderPath", "\\u6253\\u5f00\\u811a\\u672c\\u914d\\u7f6e")) and "networkSettingsGearAndScriptParserSubpageStayInsideNetworkSettings" in network_ui_test,
    "episode playback retains the exact selected episode and complete hydrated list": "NetworkEpisodeJson.encode(allEpisodes)" in detail and "EXTRA_CURRENT_EPISODE_ID, episode.id" in detail and "EXTRA_EPISODES, episodesPayload" in live and "EXTRA_CURRENT_EPISODE_ID, episode.id" in live,
    "episode playback resolves official media before falling back to site scripts": "NetworkMediaResolver.resolve(this@NetworkDetailActivity, site, episode, seriesTitle)" in detail and "networkResolvedMediaPlayerIntent(" in detail and "NetworkMediaResolver.resolve(context, site, episode, show.title)" in read("network/src/androidTest/java/com/omniplayer/NetworkSearchParityAcceptanceTest.kt") and "NetworkNormalVideoProcessor.processNormalVideo(context, site, episode, seriesTitle)" in resolver,
    "episode fallback stays on the selected provider page": "if (isSelectedProviderPage(playbackSite, providerEpisodeUrl))" in web_player and "ResolvedMedia.NeedsScript(" in web_player and "NetworkParseSources.enabled(context)" not in resolver,
    "provider page uses the in-app player handoff": "NetworkWebPlayerActivity.EXTRA_URL, resolved.pageUrl" in detail and "NetworkPlayerActivity.EXTRA_URL" in detail and "Intent.ACTION_VIEW" not in detail,
    "visible ad and login popups are dismissed without submitting credentials": all(token in web_player for token in ('[role="dialog"]', "aria-modal", "closeGlyph", "no thanks", "\u7a0d\u540e", "control.click()")) and "submit()" not in web_player and "signIn" not in web_player,
    "Bilibili season links are built from each episode id": 'epId.isNotBlank() -> "https://www.bilibili.com/bangumi/play/ep$epId"' in search_sources and "bilibiliSeasonRowsAlwaysUseTheirOwnEpisodeUrl" in tests,
    "Bilibili detail uses identity-scoped episodes without adjacent seasons": "selectSeriesEpisodeCandidates" in catalog and "var nativeProvider = provider.id in NetworkSiteSearchAdapters.providerSiteIds()" in catalog and "adjacent seasons" in catalog,
    "cloud episode lookup rejects absent and ambiguous episode numbers": "selectExactEpisode" in read("network/src/main/java/com/omniplayer/network/NetworkCloudLibrary.kt") and "cloudEpisodeSelectionNeverFallsBackToFirst" in tests,
    "network player explicitly applies system-bar insets outside fullscreen": "WindowInsets.systemBars" in player and "if (fullScreen) Modifier else Modifier.windowInsetsPadding" in player,
    "native player uses Media3 inside the app": "player.setMediaItem(buildNetworkMediaItem(uri, rawUrl, requestHeaders))" in player,
    "network player uses metadata rotation without provider-wide rotation": 'app:surface_type="texture_view"' in layout and "TextureView applies rotation metadata from the selected video format" in player and "videoSurfaceView?.rotation = 180f" not in player,
    "Bilibili detail hydration merges provider endpoint episode lists": "mergeBilibiliEpisodeLists" in adapter and "bilibiliHydrationCombinesPreviewAndCompletePublicEndpointLists" in tests,
    "network player retains shared native playback controls": all(token in player for token in ("PlaybackCommands.toggle", "PlaybackCommands.seekTo", "TrackPickerDialog", "PlayerControlsOverlay(", "LazyRow(")),
    "live acceptance fails instead of skipping when Bilibili is unreachable": "assumeTrue" not in live and "Bilibili API is unreachable" in live,
    "live acceptance asks Media3 to render a publicly playable episode": "onRenderedFirstFrame" in live and "val resolved = publicEpisodes.map" in live,
    "remote site workflow includes settings UI and selected-episode playback acceptance": "com.omniplayer.NetworkPlaybackUiTest" in site_workflow and "everyPublicShowboyEpisodeMapsToItsOwnPlayableMedia" in live and "position >= 1_000L" in live and "EXTRA_CURRENT_EPISODE_ID" in live,
    "network acceptance reuses installed GitHub CLI before attempting network install": "Get-Command gh.exe -ErrorAction SilentlyContinue" in site_workflow and "The installed GitHub CLI could not start." in site_workflow,
}
checks["selected provider episode starts its own page media before native handoff"] = "START_SELECTED_EPISODE_SCRIPT" in web_player and "candidate.play()" in web_player and "onRenderedFirstFrame" in live
checks["cross-origin parser media is promoted only during active parser playback"] = "shouldInterceptRequest" in web_player and "if(!activeVideo) return" in web_player and 'if (!payload.optBoolean("selectedPageVideo")) {' in web_player and "selectCapturedParserMedia" in web_player and "isParserPage = activePageUrl in fallbackPageUrls" in web_player and "playbackActive = isPlaybackActive()" in web_player
checks["network player exposes quality, audio/subtitles, speed, episode list, favorite, and fullscreen controls"] = all(token in network_player for token in ("Icons.Default.HighQuality", "Icons.Default.Subtitles", "onSpeedSelected", "Icons.Default.PlaylistPlay", "Icons.Default.FavoriteBorder", "onToggleFullscreen", "selectEpisode(episode)")) and "speedMenu = true" in read("core/src/main/java/com/omniplayer/core/media/PlayerUi.kt") and "snapshot.bufferedMs" in read("core/src/main/java/com/omniplayer/core/media/PlayerUi.kt")
checks["network player track picker only disables captions and can restore automatic audio or quality"] = "index == null && type == C.TRACK_TYPE_TEXT" in network_player and "clearOverridesOfType(type)" in network_player and "parameters.setOverrideForType(TrackSelectionOverride(group, index))" in network_player
checks["required login and membership gates remain visible instead of being bypassed"] = "onAccessRestricted" in web_player and "login required" in web_player and "candidate.muted=true" not in web_player
checks["network entry preloads the configured userscript before playback is requested"] = "NetworkScriptLoader.preload(applicationContext)" in home and "fun preload(context: Context)" in read("network/src/main/java/com/omniplayer/network/NetworkScriptLoader.kt")
checks["saving, restoring, or importing a userscript starts its preload immediately"] = settings_screen.count("NetworkScriptLoader.preload(applicationContext)") == 3
checks["cloud matrix records passing tests and measured first-frame latency for each site/query pair"] = all(token in cloud_workflow for token in ("timeout-minutes: 180", "adb logcat -c", "NetworkPlaybackEvidence:I", "frame=true.*ttffMs=[0-9]+", "grep -q 'OK (1 test)'", "PASS $site $query with first-frame evidence", "instrumentation_passed=false"))
checks["selected page retains explicit popup dismissal without submitting credentials"] = "requiresLogin" in web_player and "control.click()" in web_player and "submit()" not in web_player and "signIn" not in web_player
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + label)
failed = [label for label, passed in checks.items() if not passed]
if failed: raise SystemExit("Failed checks: " + "; ".join(failed))
