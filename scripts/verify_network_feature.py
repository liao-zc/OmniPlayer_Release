"""Static acceptance checks for Network Playback's native catalog and player."""
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8")
settings = read("settings.gradle.kts")
app_gradle = read("app/build.gradle.kts")
home = read("app/src/main/java/com/omniplayer/MainActivity.kt")
global_settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
settings_catalog = json.loads(read("app/src/main/assets/settings/catalog.json"))
sites = read("network/src/main/java/com/omniplayer/network/NetworkSites.kt")
catalog = read("network/src/main/java/com/omniplayer/network/NetworkCatalog.kt")
adapters = read("network/src/main/java/com/omniplayer/network/NetworkSiteAdapters.kt")
models = read("network/src/main/java/com/omniplayer/network/model/NetworkModels.kt")
search_adapters = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt")
detail = read("network/src/main/java/com/omniplayer/network/NetworkDetailActivity.kt")
catalog_tests = read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
search_matrix_test = read("network/src/test/java/com/omniplayer/network/NetworkSearchMatrixFixtureTest.kt")
network_gradle = read("network/build.gradle.kts")
network_home = read("network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt")
network_settings = read("network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt")
downloads = read("network/src/main/java/com/omniplayer/network/NetworkDownloads.kt")
library = read("network/src/main/java/com/omniplayer/network/NetworkLibrary.kt")
network_player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
network_player_layout = read("network/src/main/res/layout/network_player_view.xml")
network_ui_test = read("network/src/androidTest/java/com/omniplayer/NetworkPlaybackUiTest.kt")
network_bili_live_test = read("network/src/androidTest/java/com/omniplayer/NetworkBilibiliLiveAcceptanceTest.kt")
android_regression_runner = read("scripts/run_android_regressions.sh")
local_full_ci_runner = read("scripts/run_local_full_ci.ps1")
manifest = read("network/src/main/AndroidManifest.xml")

expected = {
    "https://www.iqiyi.com/",
    "https://v.qq.com/",
    "https://youku.com/",
    "https://www.mgtv.com/",
    "https://www.bilibili.com/",
}
checks = {
    "network is an independent Gradle library composed by app": 'include(":app", ":core", ":magnet", ":live", ":network"' in settings and 'implementation(project(":network"))' in app_gradle,
    "portrait home cards expose Network Playback with a compact scrollable two-column layout": "NetworkHomeActivity::class.java" in home and "verticalScroll(rememberScrollState())" in home and "height(132.dp)" in home and "height(136.dp)" in home,
    "global setting uses the requested label": "settingsSections.forEach" in global_settings and any(row.get("id") == "network" and row.get("title") == "\u7f51\u64ad\u8bbe\u7f6e" and row.get("route") == "feature" for row in settings_catalog.get("sections", [])),
    "exactly five default video sites retain their requested addresses": all(row in sites for row in expected) and 'NetworkSite("1905"' not in sites and 'NetworkSite("ixigua"' not in sites,
    "search query URLs are encoded and history caps at 50 recent terms with clearing": "URLEncoder.encode(" in models and "everyBuiltInSiteEncodesQueryAndReturnsItsOwnOfficialFixtureResult" in search_matrix_test and '.take(50)' in sites and "clearHistory(context" in sites,
    "network home uses native extracted cards, search/history, and management tabs": all(token in network_home for token in ("NetworkSearchAcceptance.fetch", "Icons.Default.Search", "Icons.Default.History", "NetworkTab.Playlist", "NetworkTab.Tasks", "NetworkTab.History")),
    "switching sites loads selected homepage recommendations as cards without a title or task polling": "LaunchedEffect(site.id, query.isBlank())" in network_home and "if (query.isBlank()) loadPage(site.homepage)" in network_home and 'if (site.id == "wsyzy")' in catalog and "NetworkCloudLibrary.recommendationPage(page)" in catalog and 'Text("${site.name} 推荐"' not in network_home and "items(orderedVideos" in network_home and "LaunchedEffect(tab) { while (true)" in network_home,
    "website entries show name, homepage, and per-site deletion": 'OmniManagedEntryCard(title = site.name, subtitle = site.homepage' in network_settings and 'onDelete = {' in network_settings and 'Text(title,' in read('core/src/main/java/com/omniplayer/core/ui/OmniActions.kt') and 'Text(subtitle,' in read('core/src/main/java/com/omniplayer/core/ui/OmniActions.kt') and "\u5220\u9664\u89c6\u9891\u7f51\u7ad9" not in network_settings,
    "network downloads default to Downloads/network": 'FeatureDownloadDirectories.path(context, "network")' in sites and 'Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), feature' in read("core/src/main/java/com/omniplayer/core/preferences/FeatureDownloadDirectories.kt"),
    "download settings display the absolute phone directory and keep a manually saved path": "Text(folderPath" in network_settings and "savedFolderPath" in network_settings and "canonicalPath" in network_settings,
    "download folder chooser uses shared in-app browser with parent, cancel, and validation": all(token in network_settings for token in ("DeviceDirectoryBrowserDialog", "showDirectoryPickerPrompt", "showFolderChooser", "SettingsStore.validateRoot(selected.absolutePath)", "savedFolderPath")) and "BackHandler(enabled = showDirectoryPickerPrompt)" in network_settings and "OpenDocumentTree()" not in network_settings,
    "canceling folder selection leaves the saved download path unchanged": "folderPath = savedFolderPath; showFolderChooser = false" in network_settings and "savedFolderPath = it.canonicalPath" in network_settings,
    "network home title row is left aligned, dark, and 56dp": 'height(56.dp)' in network_home and r'Text("\u7f51\u7edc\u64ad\u653e"' in network_home and 'color = Color(0xFF263238)' in network_home and "Modifier.weight(1f)" in network_home,
    "network home search field matches Magnet sizing and teal search toolbar": "heightIn(min = 58.dp)" in network_home and "background(Color(0xFF087F79))" in network_home and "OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White" in network_home,
    "network search action remains an icon button in the unified toolbar": r'Icon(Icons.Default.Search, "\u641c\u7d22", tint = Color.White)' in network_home and r'Icon(Icons.Default.History, "\u641c\u7d22\u5386\u53f2", tint = Color.White)' in network_home,
    "website selector omits duplicate network settings while global settings retain the entry": r'Text("\u7f51\u64ad\u8bbe\u7f6e")' not in network_home and any(row.get("id") == "network" and row.get("route") == "feature" for row in settings_catalog.get("sections", [])),
    "network header has dark back/title styling": 'Icon(Icons.Default.ArrowBack' in network_home and 'tint = Color(0xFF263238)' in network_home and r'Text("\u7f51\u7edc\u64ad\u653e"' in network_home,
    "network header opens its own Network settings page": r'contentDescription = "\u7f51\u64ad\u8bbe\u7f6e"' in network_home and 'NetworkSettingsActivity::class.java' in network_home and 'putExtra("section", "magnet")' not in network_home,
    "script and parser preferences use a nested settings page": all(token in network_settings for token in ("showScriptParseSettings", "parse-actions", "BackHandler(enabled = showScriptParseSettings", "\\u6253\\u5f00\\u811a\\u672c\\u914d\\u7f6e")) and "networkSettingsGearAndScriptParserSubpageStayInsideNetworkSettings" in network_ui_test,
    "script card is outside website scrolling and precedes download location": network_settings.index("LazyColumn(") < network_settings.index("items(sites, key = { it.id })") < network_settings.index("if (!showScriptParseSettings) OmniActionButton(onClick = { adding = true") < network_settings.index("padding(top = 8.dp)") < network_settings.index("Text(folderPath"),
    "network content is lowered below system status/navigation bars": '.safeDrawingPadding()' in network_home and 'isAppearanceLightStatusBars = true' in network_home,
    "network MoreVert selector matches Magnet vertical-dots icon size": 'Icons.Default.MoreVert' in network_home and 'modifier = Modifier.size(30.dp)' in network_home and r'contentDescription = "\u9009\u62e9\u641c\u7d22\u7f51\u7ad9"' in network_home,
    "network Favorites navigation shares the Bookmarks icon with Magnet": 'tab == NetworkTab.Favorites' in network_home and 'OmniNavigationIcons.Favorites' in network_home and 'val Favorites = Icons.Default.Bookmarks' in read("core/src/main/java/com/omniplayer/core/ui/OmniActions.kt"),
    "selected local folders support download, pause, resume, deletion, and completed-file playback": all(token in downloads for token in ("DocumentFile.fromTreeUri", "openOutputStream", '"Range"', '"wa"', "fun pause", "fun resume", "fun delete")) and "content://" in network_player,
    "ad frames and download-app prompts are not displayed": "AndroidView" not in network_home and "WebView" not in network_home and "DownloadListener" not in network_home,
    "playlist, favorites, download tasks, and playback history have independent persisted stores": all(token in library for token in ("PLAYLIST_KEY", "FAVORITES_KEY", "HISTORY_KEY", "fun addFavorite")) and "network-player-downloads" in downloads,
    "network home shares the four-item bottom navigation and supports favorite toggle": all(token in network_home for token in ("height(56.dp)", "OmniBottomNavigation", "OmniNavigationIcons.Play", "OmniNavigationIcons.Tasks", "OmniNavigationIcons.Favorites", "OmniNavigationIcons.History", "Icons.Default.FavoriteBorder", "Icons.Default.MoreVert", "onFavorite")),
    "website settings cards use compact two-line layout": "OmniManagedEntryCard" in network_settings and "Modifier.fillMaxWidth().height(64.dp)" in read("core/src/main/java/com/omniplayer/core/ui/OmniActions.kt") and "maxLines = 1" in read("core/src/main/java/com/omniplayer/core/ui/OmniActions.kt"),
    "network management lists support separate task and content delete/clear actions": all(token in network_home for token in ("onDeleteRecord", "onClearRecords", "onDeleteTask", "onClearTasks", "onPauseTask", "onResumeTask")),
    "network video uses the in-app Media3 player and shared transport controls": all(token in network_player for token in ("ExoPlayer", "PlayerView", "PlayerGestureLayer(", "TrackPickerDialog", "PlaybackCommands", "PlayerControlsOverlay", "changeFullScreen", "playAdjacent")),
    "network activities remain declared in the feature library": all(activity in manifest for activity in ("NetworkHomeActivity", "NetworkDetailActivity", "NetworkSettingsActivity", "NetworkPlayerActivity")),
    "network management content stays above the persistent bottom navigation": "modifier = Modifier.weight(1f)," in network_home and "private fun NetworkManagementTab(\n    modifier: Modifier = Modifier," in network_home and "Column(modifier.fillMaxWidth().padding" in network_home,
    "each of five configured platforms has independent search/detail/episode/media rules": all(f'"{site}" to NetworkSearchStrategy_{site.title()}.siteRules' in adapters for site in ("iqiyi", "tencent", "youku", "mango", "bilibili")) and all(token in catalog for token in ("rules.searchCards", "fetchDetail", "parseDetail", "resolveEpisodeMedia", "rules.mediaSelectors")),
    "catalog, detail, and library DTOs live in the network model package": all(token in models for token in ("data class NetworkSite", "data class NetworkVideo", "data class NetworkEpisode", "data class NetworkEpisodeGroup", "data class NetworkDetail", "data class NetworkRecord")) and "import com.omniplayer.network.model.*" in catalog,
    "detail pages expose selectable episodes and resolve only public media": all(token in models for token in ("data class NetworkEpisode", "data class NetworkEpisodeGroup", "data class NetworkDetail")) and all(token in catalog for token in ("NetworkEpisodeGroup", "NetworkEpisode(", "extractPublicMedia", "isDirectMedia")),
    "search result opens native details and selected episode launches the in-app player": all(token in network_home for token in ("openDetail(video, resultSite, false)", "NetworkDetailActivity.EXTRA_PAGE_URL")) and all(token in detail for token in ("fetchDetail(site, video)", "detail!!.groups", "NetworkMediaResolver.resolve", "NetworkPlayerActivity.EXTRA_URL")),
    "episode play action stays inside the app and sends resolved media to NetworkPlayerActivity": "Intent(Intent.ACTION_VIEW" not in detail and "Intent.ACTION_VIEW" not in network_player and "Intent(this, NetworkPlayerActivity::class.java)" in detail,
    "bilibili season search cards hydrate complete public episode lists beyond previews": all(token in search_adapters for token in ("parseBilibiliSearchEpisodes", 'season_id', 'eps', "pgc/view/web/season?season_id=", 'optJSONArray("episodes")')) and all(name in catalog_tests for name in ("bilibiliSeasonSearchPreviewHydratesAllFortyEpisodesFromPublicSeasonData", "bilibiliSearchReadsNestedMediaSeasonMetadataAndFiltersNavigationRows", "bilibiliSeasonEpisodesUseEpIdLinks")) and "everyPublicShowboyEpisodeMapsToItsOwnPlayableMedia" in network_bili_live_test,
    "bilibili public episode playback resolves media for the in-app player": "pgc/player/web/playurl?ep_id=" in search_adapters and "resolveBilibiliPublicMedia" in search_adapters,
    "network playback uses the in-app player with a rotation-aware texture surface": "R.layout.network_player_view" in network_player and 'app:surface_type="texture_view"' in network_player_layout,
    "network player content remains below system bars": "WindowInsets.systemBars" in network_player and "if (fullScreen) Modifier else Modifier.windowInsetsPadding" in network_player and "playerLocation[1] >= statusBarHeight" in network_ui_test,
    "emulator regression verifies native player surface and status-bar clearance": "networkPlayerUsesTheInAppTextureSurfaceForVideoRotation" in network_ui_test and "videoSurfaceView is TextureView" in network_ui_test,
    "offline full CI explicitly leaves external provider acceptance pending": "OMNI_SKIP_LIVE_SITE_ACCEPTANCE" in android_regression_runner and "NetworkSearchParityAcceptanceTest,com.omniplayer.NetworkBilibiliLiveAcceptanceTest" in android_regression_runner and "[switch]$SkipLiveSiteAcceptance" in local_full_ci_runner,
    "public HLS/DASH formats are handled by Media3 playback modules": all(token in catalog for token in (".m3u8", ".mpd")) and "media3-exoplayer-hls" in network_gradle and "media3-exoplayer-dash" in network_gradle,
    "offline fixtures cover each built-in platform and custom-site fallback": "everyBuiltInSiteHasIndependentDetailEpisodeRules" in catalog_tests and "customSiteUsesGenericEpisodeRules" in catalog_tests and "builtInSiteIds" in adapters,
    "login navigation rows are filtered and DRM playback uses Media3 configuration": "isLoginOrDownload" in catalog and "WebView" not in network_home and "setDrmConfiguration(drm)" in network_player and "setLicenseRequestHeaders(requestHeaders + config.requestHeaders)" in network_player,
}
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
if not all(checks.values()):
    raise SystemExit("Network feature acceptance checks failed")
