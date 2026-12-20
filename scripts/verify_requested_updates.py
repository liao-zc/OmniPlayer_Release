"""CI checks for current playback, site selection, task management, and title handling."""
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]

def read(path):
    return (ROOT / path).read_text(encoding="utf-8")

magnet_settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
live_settings = read("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt")
network_home = read("network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt")
global_settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
settings_catalog = json.loads(read("app/src/main/assets/settings/catalog.json"))
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
policy = read("magnet/src/main/java/com/omniplayer/magnet/player/CachePlaybackPolicy.kt")
library = read("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
favorite_test = read("magnet/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt")
stream_test = read("magnet/src/androidTest/java/com/omniplayer/CachePlaybackPolicyTest.kt")
acceptance = read("magnet/src/androidTest/java/com/omniplayer/UserMagnetAcceptanceTest.kt")
network_ui_test = read("network/src/androidTest/java/com/omniplayer/NetworkPlaybackUiTest.kt")
network_sites = read("network/src/main/java/com/omniplayer/network/NetworkSites.kt")
network_sites_config = json.loads(read("network/src/main/assets/features/network/sites.json"))
network_episode_display = read("network/src/main/java/com/omniplayer/network/NetworkEpisodeDisplay.kt")
network_episode_test = read("network/src/test/java/com/omniplayer/network/NetworkEpisodeDisplayTest.kt")
movie_settings = read("movie/src/main/java/com/omniplayer/movie/MovieSettingsActivity.kt")
download_directories = read("core/src/main/java/com/omniplayer/core/preferences/FeatureDownloadDirectories.kt")
network_settings = read("network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt")
iptv_settings = read("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt")
app_build = read("app/build.gradle.kts")

checks = {
    "download-folder action uses the exact requested wording": 'Text("\\u9009\\u62e9\\u4e0b\\u8f7d\\u6587\\u4ef6\\u5939")' in magnet_settings and '\\u9009\\u62e9\\u4e0b\\u8f7d\\u76ee\\u5f55\\u2026' not in magnet_settings,
    "IPTV source cards use the shared editable and deletable management card": "OmniManagedEntryCard" in live_settings and "onEdit =" in live_settings and "onDelete =" in live_settings,
    "website selector, settings entry, selection, and persistence are covered": "DropdownMenuItem" in network_home and "settingsSections.forEach" in global_settings and any(row.get("id") == "network" and row.get("title") == "\u7f51\u64ad\u8bbe\u7f6e" and row.get("route") == "feature" for row in settings_catalog.get("sections", [])) and "Network settings gear is available" in network_ui_test and "selectedSiteLabel" in network_ui_test and "Selected website is persisted" in network_ui_test,
    "magnet parse title matches the bold large settings title": 'Text(activeFileName, modifier = Modifier.weight(1f)' in player and 'style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold' in player,
    "parse-result favorite prompts for an editable name and stores that name": 'OutlinedTextField(' in player and 'label = { Text("\u6536\u85cf\u540d\u79f0") }' in player and 'addTorrentFavorite(this@PlayerActivity, torrentFavoriteName' in player and 'title.trim().ifBlank' in library and 'My saved parse' in favorite_test and 'first { it.favoriteScope == "torrent" }.title' in favorite_test,
    "AVI streaming starts after metadata and uses verified pieces without waiting for full completion": 'MediaFormats.extension(requestedVideo.path) == "avi"' in player and 'handle.havePiece(current.streamRangeStart)' in player and 'firstPieceVerified && partialFile != null' in player and 'Start the stream when metadata is ready' in player and 'waitForAviDownloadToFinish' not in player and 'waitForAviFirstPiece' not in player and 'waitForAviCompletion' not in player,
    "AVI playback acceptance checks a first frame before file completion": 'firstFrameDownloadedBytes in 0 until firstFrameFileSize' in acceptance,
    "magnet player keeps one Media3 surface without built-in controls": 'setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)' in player and 'useController = false' in player and player.count('inflate(R.layout.player_surface') == 1 and 'PlayerControlsOverlay(' in player,
    "all-network video is first and migrates to the initial default": ".sortedByDescending { it.defaultSelected }" in network_sites and "KEY_DEFAULT_SITES_MIGRATED" in network_sites and "KEY_DEFAULT_SITE_SELECTION_MIGRATED" in network_sites and any(row.get("id") == "wsyzy" and row.get("defaultSelected") is True for row in network_sites_config.get("sites", [])),
    "network task list supports download controls, playback, and partial preview": 'Icons.Default.Download' in network_home and 'Icons.Default.PlayArrow' in network_home and 'onOpenTask = { task -> openNetworkTask(task) }' in network_home and 'task.url' in network_home,
    "selected all-network result title survives incorrect episode metadata": 'preferSelectedSeries = site.id == "wsyzy"' in read("network/src/main/java/com/omniplayer/network/NetworkNormalVideoProcessor.kt") and 'selectedCloudSearchResultRemainsCanonicalWhenEpisodeMetadataContainsDatePrefixes' in network_episode_test and 'preferSelectedSeries = siteId == "wsyzy"' in read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt"),
    "all feature downloads use app-scoped per-feature Downloads folders": 'context.getExternalFilesDir(null)' in download_directories and 'File(File(appFiles, "Downloads"), feature)' in download_directories and 'migrateLegacyDefault(context, "network", saved)' in network_sites and 'FeatureDownloadDirectories.path(context, "movie")' in movie_settings and 'FeatureDownloadDirectories.path(c, "magnet")' in read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt"),
    "movie source management keeps its heading and add action outside the scrolling source list": movie_settings.find('Text("接口源"') < movie_settings.find('items(sources, key = { it.id })') < movie_settings.find('Text("添加接口源")') < movie_settings.find('Text("\\u4e0b\\u8f7d\\u4f4d\\u7f6e"') and movie_settings.count('OmniActionButton(') >= 2,
    "magnet exposes editable engine cards and follows the most recent selection": 'SearchEngineManagementPanel(' in magnet_settings and 'DropdownMenu(menu' not in magnet_settings and 'Text("默认搜索引擎' not in magnet_settings and 'SearchEngineStore.select(context, engine)' in read("magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt"),
    "all feature settings share the app font family, scale, and typography": all('AppTheme(' in source for source in (global_settings, movie_settings, network_settings, iptv_settings, read("magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt"))),
    "movie acceptance enables real host-player frame verification": 'testInstrumentationRunnerArguments["movieOnlineAcceptance"] = "true"' in app_build and 'testInstrumentationRunnerArguments["moviePlaybackAcceptance"] = "true"' in app_build,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
if not all(checks.values()):
    raise SystemExit("Requested update checks failed")
print(f"PASS | {len(checks)} requested-update acceptance checks")
