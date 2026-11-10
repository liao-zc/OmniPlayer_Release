"""Regression checks for magnet settings and Bilibili playback behavior."""
from pathlib import Path
import re
ROOT = Path(__file__).resolve().parents[1]
def read(path):
    return (ROOT / path).read_bytes().decode("utf-8", errors="strict")
settings = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), read("magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt"))
adapter = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt")
catalog = read("network/src/main/java/com/omniplayer/network/NetworkCatalog.kt")
tests = read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
layout = read("network/src/main/res/layout/network_player_view.xml")
live = read("app/src/androidTest/java/com/omniplayer/NetworkBilibiliLiveAcceptanceTest.kt")
ui_test = read("app/src/androidTest/java/com/omniplayer/MagnetSettingsEncodingTest.kt")
for label, source in (("settings",settings),("adapter",adapter),("player",player),("instrumentation",ui_test)):
    if "\ufffd" in source or re.search(r'"[^"\n]*\?{2,}[^"\n]*"', source):
        raise SystemExit("Unreadable replacement text in " + label)
checks = {
    "magnet engine labels and actions are readable": all(s in settings for s in ("\u641c\u7d22\u5f15\u64ce\u7ba1\u7406", "\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce", "\u7f16\u8f91\u641c\u7d22\u5f15\u64ce", "\u7f51\u7ad9\u5730\u5740", "\u641c\u7d22\u5730\u5740\u6a21\u677f", "\u4fdd\u5b58", "\u53d6\u6d88")) and all(s in ui_test for s in ("\u540d\u79f0", "\u7f51\u7ad9\u5730\u5740", "\u4fdd\u5b58", "\u53d6\u6d88")),
    "Bilibili media search endpoint fallback parses season results": "search_type=media_bangumi" in adapter and "parseBilibiliMediaSearch" in adapter and "bilibiliMediaSearchEndpointReturnsSeasonAndPreviewEpisodeMetadata" in tests,
    "Bilibili AV collection expands all page URLs": 'it.url.contains("/video/av", true)' in live and "bilibiliAvCollectionExpandsAllPagesUsingTheResolvedBvid" in tests,
    "Bilibili UGC season sections expand into unique episode links": "visitSections(data.opt(\"ugc_season\"))" in adapter and "bilibiliUgcSeasonExpandsEveryNestedEpisodeAndBuildsPublicLinks" in tests,
    "Bilibili search exposes av collection episode count from title": "bilibiliSearchReadsEpisodeCountFromAvCollectionTitle" in tests and "$title" in adapter,
    "Bilibili navigation labels are filtered": all(s in adapter for s in (r"\u66f4\u591a", r"\u5168\u90e8", r"\u5c55\u5f00", r"\u67e5\u770b\u5168\u90e8", r"\u4e0b\u4e00\u9875", r"\u4e0a\u4e00\u9875")) and "bilibiliEpisodeCollectionFiltersNavigationLabelsWithoutDroppingEpisodes" in tests,
    "season parser includes nested episode sections": "bilibiliSeasonEpisodeRows" in adapter and "bilibiliSeasonEpisodesIncludeNestedSpecialSectionsWithoutNavigationRows" in tests,
    "episode URL resolver feeds Media3 inside the app": (
        "NetworkSiteSearchAdapters.resolvePublicMedia(site, episode, document)" in catalog
        and "NetworkCatalog.resolveEpisodeMedia(siteForIntent(), episode)" in read("network/src/main/java/com/omniplayer/network/NetworkDetailActivity.kt")
        and "player.setMediaItem(MediaItem.fromUri(uri))" in player
    ),
    "Media3 player uses rotation-aware TextureView": 'app:surface_type="texture_view"' in layout and "RESIZE_MODE_FIT" in player,
    "live acceptance fails instead of skipping when Bilibili is unreachable": "assumeTrue" not in live and "Bilibili API is unreachable" in live,
    "live acceptance asks Media3 to render a non-VIP episode": "onRenderedFirstFrame" in live and "val resolved = playableEpisodes.map" in live,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + label)
failed = [label for label, passed in checks.items() if not passed]
if failed: raise SystemExit("Failed checks: " + "; ".join(failed))
