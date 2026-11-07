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

site_ids = {"iqiyi", "tencent", "youku", "mango", "bilibili", "1905", "ixigua"}
profiles = re.findall(r'^\s*"([a-z0-9]+)" to generic\.copy\(', adapters, re.M)
assert set(profiles) == site_ids, f"Site adapter map mismatch: {profiles}"
for profile in re.findall(r'"([a-z0-9]+)" to generic\.copy\((.*?\n        )\)', adapters, re.S):
    site_id, body = profile
    for rule in ("searchCards", "titleSelectors", "posterSelectors", "detailTitleSelectors", "episodeSelectors", "mediaSelectors"):
        assert rule in body, f"{site_id} is missing its {rule} rule"
assert "fun fetchDetail" in catalog and "internal fun parseDetail" in catalog
assert "fun resolveEpisodeMedia" in catalog and "extractPublicMedia" in catalog
assert "NetworkDetailActivity::class.java" in home and "openDetail(video, site, false)" in home
assert "NetworkCatalog.fetchDetail(site, video)" in detail and "NetworkCatalog.resolveEpisodeMedia" in detail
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
print(f"PASS: {len(site_ids)} independent built-in site profiles, detail/episode/public-media routes, native player handoff and offline fixture coverage")
