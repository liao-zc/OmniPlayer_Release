from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]
def read(path):
    return (ROOT / path).read_text(encoding="utf-8")

main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
search = read("magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt")
history = read("magnet/src/main/java/com/omniplayer/magnet/library/HistoryStore.kt")
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
shared_player = read("core/src/main/java/com/omniplayer/core/media/PlayerUi.kt")
live = read("live/src/main/java/com/omniplayer/live/channels/IptvActivity.kt")
iptv_sources = json.loads(read("live/src/main/assets/features/live/sources.json"))
live_player = read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
layouts = [read(f"magnet/src/main/res/layout/{name}") for name in ("player_controls.xml", "player_overlay_controls.xml")]

checks = {
    "magnet bottom tabs are playback, tasks, favorites, history via the shared navigation": all(token in main for token in ("OmniBottomNavigation", r'OmniNavigationItem("\u64ad\u653e"', r'OmniNavigationItem("\u4efb\u52a1"', r'OmniNavigationItem("\u6536\u85cf"', r'OmniNavigationItem("\u5386\u53f2"')) and main.index(r'OmniNavigationItem("\u64ad\u653e"') < main.index(r'OmniNavigationItem("\u4efb\u52a1"') < main.index(r'OmniNavigationItem("\u6536\u85cf"') < main.index(r'OmniNavigationItem("\u5386\u53f2"'),
    "history is reachable from the shared bottom tab and not embedded in playback": r'OmniNavigationItem("\u5386\u53f2"' in main and r'selectedTab = "\u5386\u53f2"' in main and 'TextButton(onClick={selectedTab="???"})' not in main,
    "search actions are ordered search, history, settings menu": search.index('IconButton(onClick = onSearch') < search.index('IconButton(onClick = { historyMenu = true') < search.index('IconButton(onClick = { onEngineMenu(true)'),
    "magnet settings opens the shared settings category menu": '.putExtra("section", "menu")' in main,
    "magnet settings uses the current gear action and black player icon": 'Icon(Icons.Default.Settings, contentDescription = "磁播设置")' in main and 'Icon(Icons.Default.Settings, "设置", tint = Color.Black)' in player,
    "verified complete cached media uses local file playback": 'StoredVideos.verifiedLocalFile(task, file)' in player and 'CachePlaybackPolicy.useVerifiedLocalFile(file.size, verifiedBytes, true, localFile.length())' in player and 'val verifiedBytes = if (task.complete && file.index in task.selected) file.size else file.done' in player and 'if (verifiedLocalFile) DefaultDataSource.Factory(this)' in player and 'StoredVideos.verifiedLocalFile(task, file)' in read("magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt"),
    "bottom navigation omits duplicate search entry": 'label = { Text("搜索") })' not in main and 'selectedTab == "搜索" || selectedTab == "搜索结果"' not in main,
    "download task library has no separate cache tab": '"任务" -> ManagedLibrary("下载任务"' in main and "FilterChip(selected = taskTab" not in main and '"缓存" ->' not in main,
    "search history icon and recent query picker": 'Icons.Default.History' in search and 'recentSearches.take(50)' in search,
    "search action is icon only": 'IconButton(onClick = onSearch' in search and 'Text("搜索", style = MaterialTheme.typography.titleMedium)' not in search,
    "search results use source pages without app-side ten-item paging": 'localPage' not in search and 'drop((localPage - 1) * 10).take(10)' not in search,
    "search results deduplicate and show magnet links": 'distinctBy { magnetIdentity(it.magnet) }' in search and 'Text(item.magnet' in search,
    "search size sorting exists": '"大小" -> compareBy<MagnetResult> { it.bytes }' in search and '"大小"' in search,
    "search playback and task histories are independently managed": 'val sections = listOf("搜索", "播放", "任务")' in history and 'HistoryStore.clear(context, normalizedKind)' in history and 'Icons.Default.ContentCopy' in history and 'HistoryStore.remove(context, recordKind, entry.source)' in history,
    "previous cached/downloaded file control is connected": 'playPreviousStored()' in player and 'onPrev = { playPreviousStored() }' in player and 'if (onPrev != null)' in shared_player and 'Icons.Default.SkipPrevious' in shared_player and all('android:id="@+id/player_previous"' in x for x in layouts),
    "download ranges overlay the single playback timeline without a second bar": 'Text(CacheCoverage.describe(cacheRanges' not in player and 'timelineOverlay = {' in player and 'CacheCoverageView(context)' in player and 'view.submit(coverage, activeFile?.size ?: 0L, coverageDescription)' in player and shared_player.count('Slider(') == 1 and 'timelineOverlay?.invoke(this)' in shared_player,
    "seekbar remains active for duration and dragging": 'Slider(' in shared_player and 'enabled = duration > 0L' in shared_player and 'if (onSeekTo != null) onSeekTo(preview) else player?.let { PlaybackCommands.seekTo(it, preview) }' in shared_player and 'onSeekTo = { seekWithPriority(active, it) }' in player,
    "fullscreen transition keeps VLC surface attached and scales to the visible video frame": 'rememberPlaybackSnapshot(player)' in shared_player and 'onToggleFullscreen = { changeFullscreen(!fullscreen) }' in player and 'app:surface_type="texture_view"' in read("magnet/src/main/res/layout/player_surface.xml") and 'setWindowSize(width, height)' in read("magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt") and 'visibleWidth' in read("magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt"),
    "magnet controller keeps the same action set and touch target through buffering": player.count('actionContent = playerActions') == 2 and 'CONTROL_ACTION_HEIGHT_DP = 48' in shared_player and 'CONTROL_ICON_SIZE_DP = 24' in shared_player,
    "live stream has one buffering indicator, inline controls and colored connection speed": live_player.count("CircularProgressIndicator(") == 1 and "setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)" in live_player and "receiveSpeedBps" in live_player and "formatNetworkSpeed(receiveSpeedBps)" in live_player and "if (liveStream)" in live_player and "LinearProgressIndicator" not in live_player,
    "live source restores its cached playlist and refreshes through user or initial-load actions": any(row.get("name") == "IPTV_ALL" and row.get("url") == "https://testingcf.jsdelivr.net/gh/liao-zc/iptv-live@main/IPTV_ALL.m3u" for row in iptv_sources.get("sources", [])) and "cachedPlaylist(context" in live and "IptvStore.savePlaylist(this@IptvRefreshService" in read("live/src/main/java/com/omniplayer/live/source/IptvRefreshService.kt") and "LaunchedEffect(refreshState.requestId" in live and "LaunchedEffect(Unit)" in live and "loadPlaylist(target)" in live,
    "live channel chooser uses full loaded playlist from favorites": 'IptvSession.channels = channels' in live and 'Text("电视直播", fontWeight = FontWeight.Bold)' in live,
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + "\t" + name)
out = ROOT / "manual-shots" / "recent-requirements-verification.json"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(json.dumps([{"check": name, "passed": ok} for name, ok in checks.items()], ensure_ascii=False, indent=2), encoding="utf-8")
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
