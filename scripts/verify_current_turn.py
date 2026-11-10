from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]

def read(path):
    return (ROOT / path).read_text(encoding="utf-8")

main=read("app/src/main/java/com/omniplayer/MainActivity.kt")
player=read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
vlc=read("magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt")
updater=read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
receiver=read("core/src/main/java/com/omniplayer/core/update/UpdateReceivers.kt")
tasks=read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
library=read("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
managed=read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
stored=read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
settings=read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
ui_helper=read("scripts/capture_usage_screenshots.py")
live_player=read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
search_ui=read("magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt")
engine_store=read("magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt")
display=read("core/src/main/java/com/omniplayer/core/preferences/DisplaySettings.kt")
checks={
    "emulator helper waits through transient ANR dialog": "def dismiss_system_anr(tree: ET.Element) -> bool:" in ui_helper and '"android:id/aerr_wait"' in ui_helper and "dismiss_system_anr(tree)" in ui_helper,
    "magnet settings opens magnet-only section": 'putExtra("section", "magnet")' in main,
    "global settings remains reachable from home": 'putExtra("section", "menu")' in main,
    "new package id uses Android app-owned storage without restore prompt": 'applicationId = "com.OmniPlayer"' in read("app/build.gradle.kts") and 'getExternalFilesDir(null) ?: c.filesDir' in read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt") and "retention-access-prompt-dismissed" not in main,
    "home tab survives activity recreation": "var selectedTab by rememberSaveable" in main,
    "home cards use landscape row": 'if (landscape) Row(Modifier.weight(1f).fillMaxWidth()' in main,
    "player controls are not reset visible on every AndroidView update": "if (player != null && !floating) overlay.visibility = View.VISIBLE" not in player,
    "released surface view detaches its player without clearing the active overlay": "PlayerControlsOverlay(" in player and "player = active" in player and "onRelease = { view -> view.player = null }" in player,
    "media metadata is cached by source during UI refresh": "private fun mediaFactsFor(source: String, task: TorrentTask, file: TaskFile)" in player and "MediaFacts.save(this,link" not in player,
    "update invokes Android package installer": "Intent(Intent.ACTION_INSTALL_PACKAGE)" in updater and "FLAG_GRANT_READ_URI_PERMISSION" in updater,
    "package replacement reconciles installed version": "AppUpdater.reconcileInstalledUpdate(context)" in receiver and "UpdateInstallNotice.show(context)" in receiver,
    "second playback uses only complete verified local files": "StoredVideos.verifiedLocalFile(current, candidate) != null" in player and "distinctBy { runCatching { it.canonicalPath }" in stored and "it.length() >= file.size" in stored,
    "completed local playback can start while torrent is paused or queued": "completeLocalFile != null || torrentReadyForStream" in player and "current.destination == null && current.files.isNotEmpty()" not in player,
    "fullscreen player has no redundant top-left return arrow": 'if (fullscreen && !floating)' not in player and "BackHandler(enabled = fullscreen && !floating)" in player,
    "download list order is stable by first download timestamp": "sortedWith(compareBy<LibraryEntry> { it.time }.thenBy { it.source })" in library and 'put("downloadCreatedAt", it.downloadCreatedAt)' in tasks and "if (task.downloadCreatedAt <= 0L) task.downloadCreatedAt = System.currentTimeMillis()" in tasks,
    "download/cache task rows use filename first and compact action/status second": "Text(displayedTitle, Modifier.weight(1f), maxLines = 1" in managed and "Icon(Icons.Default.PlayArrow" in managed and "compactRate(currentRate)" in managed and "percent}%" in managed,
    "download/cache counts exclude completed and unplayable entries": "entry.downloadedBytes >= entry.totalBytes" in managed and "?.complete != true" in managed and "!it.complete" in tasks,
    "completed file deletion removes empty nested task folders without leaving task root": "var parent = path.parentFile" in tasks and "parent != root" in tasks and "parent.list()?.isNotEmpty() == true" in tasks,
    "downloaded piece marks render on the existing seek bar and show current download rate": "CacheCoverageView(context)" in player and "view.submit(coverage" in player and "\u4e0b\u8f7d ${bytes(currentTask.payloadRate.toLong())}/\u79d2" in player and "CacheCoverageTrack(" not in player,
    "player control icons are slightly larger while preserving touch targets": all('android:padding="10dp"' in read(p) for p in ["magnet/src/main/res/layout/player_controls.xml", "magnet/src/main/res/layout/player_overlay_controls.xml"]) and "android:layout_height=\"44dp\"" in read("magnet/src/main/res/layout/player_controls.xml"),
    "deletions invalidate the sorted snapshot for both single and bulk refreshes": "val entrySnapshot = entries.toList()" in managed and "remember(entrySnapshot, sortField, descending)" in managed and "onRefresh()" in managed and "StoredVideos.delete(context, kind, selected, deleteData)" in managed,
    "download task arrow reflects the shared active state and uses download/stop/resume actions": "imageVector = Icons.Default.Download" in managed and "isDownloading" in managed and "TorrentTasks.isDownloading(resolved) -> TorrentTasks.stopDownload(resolved)" in managed and "else -> TorrentTasks.download(resolved)" in managed and "fun isDownloading(task: TorrentTask)" in tasks,
    "completed cache reopen skips foreground service startup": "if (allWantedFilesPresent(task))" in tasks and tasks.index("if (allWantedFilesPresent(task))") < tasks.index("startForegroundService(service)", tasks.index("fun obtain(")),
    "storage picker uses shared app back/cancel browser": "DeviceDirectoryBrowserDialog" in settings and "navigationRoot = java.io.File(folderRoot)" in settings and "Text(\"\u8fd4\u56de\u4e0a\u7ea7\")" in read("core/src/main/java/com/omniplayer/core/ui/DeviceDirectoryBrowserDialog.kt") and "Text(\"\u53d6\u6d88\")" in read("core/src/main/java/com/omniplayer/core/ui/DeviceDirectoryBrowserDialog.kt"),
    "live controls are fitted to the visible video bounds and below video text": "BoxWithConstraints(modifier = if (fullScreen) Modifier.fillMaxSize().align(Alignment.Center) else Modifier.padding(top = videoTop).fillMaxWidth().height(videoHeight)" in live_player and "LiveVideoLayoutPolicy.fit(maxWidth.value, maxHeight.value, videoAspectRatio)" in live_player and "Modifier.align(Alignment.BottomCenter)" in live_player and "channelListTop = videoTop + videoHeight + 8.dp" in live_player,
    "MJF engine removed and legacy selection migrated": "mjf2020.com" not in search_ui and 'isRemovedEngine(it.homepage)' in engine_store and "hadRemovedEngine" in engine_store and "migratedDefault" in engine_store,
    "background swatches render configured fill with a visible outline": "Color(argb.toInt())" in display and "backgroundColor(value)" in display and "drawCircle(DisplaySettings.backgroundColor(value))" in display and "Color(0xFF667085)" in display,
    "font import prompt supports return/cancel before picker": 'OutlinedButton(onClick={showImportPrompt=true})' in display and "if (showImportPrompt) AlertDialog(" in display and "onDismissRequest={showImportPrompt=false}" in display and "dismissButton={TextButton(onClick={showImportPrompt=false})" in display and "onImport()" in display,
    "display and search migration instrumentation tests are present": "previewSwatchColorMatchesConfiguredThemeColorExactly" in read("app/src/androidTest/java/com/omniplayer/DisplaySettingsColorTest.kt") and "removesLegacyMjfEngineAndMigratesSelectedDefault" in read("app/src/androidTest/java/com/omniplayer/SearchEngineStoreTest.kt"),
    "deleted download tasks stay deleted across persistence and restore until explicit download": "explicitly-deleted-task-ids" in tasks and "if (wasExplicitlyDeleted(c, id)) return@runCatching" in tasks and "it.id !in deleted" in tasks and "TorrentTasks.wasExplicitlyDeleted(context, hash)" in library and "clearDeletedMarker(task.id)" in tasks,
    "play-page and task-list download icons share active state transitions": "TorrentTasks.isDownloading(current) -> TorrentTasks.stopDownload(current)" in player and "current.download && (current.paused || current.queued) -> TorrentTasks.resume(current)" in player and "resolved.download && TorrentTasks.isDownloading(resolved) -> TorrentTasks.stopDownload(resolved)" in managed and "else -> TorrentTasks.download(resolved)" in managed,
    "opening a task-list file does not request a download": "else onOpen(entry)" in managed and "TorrentTasks.obtain(context, entry.source, entry.title, false)" in managed,
    "search sort changes return to the top of the result list": "LaunchedEffect(page, keyword, sortMode, sortDescending) { list.scrollToItem(0) }" in search_ui,
    "live settings title is bold and left aligned; add-source action is below source rows": 'Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically)' in read("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt") and 'Text("\u76f4\u64ad\u8bbe\u7f6e", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)' in read("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt") and 'Text("\u6dfb\u52a0\u76f4\u64ad\u6e90")' in read("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt"),
    "download/cache/settings recovery defaults are under Android/data/com.OmniPlayer/files": 'getExternalFilesDir(null) ?: c.filesDir' in read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt") and 'if (download) "Downloads" else "Cache"' in read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt") and 'getExternalFilesDir(null) ?: context.filesDir' in read("core/src/main/java/com/omniplayer/core/preferences/UserDataBackup.kt"),
    "instrumentation regressions cover delete marker, shared download state, sorting, settings and exact data path": "explicitDeleteMarkerSurvivesLibraryRefreshUntilDownloadIsRequested" in read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt") and "downloadActiveStateMatchesControlsAcrossPauseAndResume" in read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt") and '"/Android/data/com.OmniPlayer/files/Downloads"' in read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt") and '"/Android/data/com.OmniPlayer/files"' in read("app/src/androidTest/java/com/omniplayer/UserDataRetentionTest.kt"),
    "real BTIH acceptance is opt-in and has a one-command emulator runner": "realMagnetAcceptance" in read("app/src/androidTest/java/com/omniplayer/UserMagnetAcceptanceTest.kt") and "15_000L" in read("app/src/androidTest/java/com/omniplayer/UserMagnetAcceptanceTest.kt") and "UserMagnetAcceptanceTest#suppliedMagnetResolvesAndRendersVideo" in read("scripts/run_user_magnet_acceptance.ps1") and "realMagnetAcceptance=true" in read("scripts/run_user_magnet_acceptance.ps1"),
    "already-finishing player activities are not redundantly finished and exit tests wait for destruction": "it !== this && !it.isFinishing && !it.isDestroyed" in player and "player Activity destroyed after back" in read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt"),
    "audio alone cannot mark video playable; LibVLC requires a video layout": "media.videoSize.height <= 0" in player and "startPlayback(task, file, forceSoftware = true)" in player and "hasRenderableTracks(file.path, videoSize.height, decoder.audioTracksCount)" in vlc and "ignored-invalid-video-layout" in vlc and "playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED" in vlc and "audioTrackAloneCannotMarkVideoAsRenderable" in read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt") and "completedAviRendersAndPlaysToEndWithLibVlcPlayer" in read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt"),
    "completed playback reuses local file, probes metadata, and waits for the first rendered frame": "CachePlaybackPolicy.useVerifiedLocalFile(file.size, verifiedBytes, true, localFile.length())" in player and "MediaFacts.probeLocalFile(localFile)" in player and "fun probeLocalFile(file: File)" in read("core/src/main/java/com/omniplayer/core/media/MediaFacts.kt") and "task.renderedFrameAt = 0L" in player and "current?.renderedFrameAt == 0L" in player and "MediaFacts.read(this, source)" in player,
    "whole parse result favorite is separate, persistent, and reopens in parse mode": all(x in library for x in ('favoriteScope: String = "file"', 'item.optString("favoriteScope", "file")', '"favoriteScope", entry.favoriteScope', "fun addTorrentFavorite", "fun removeTorrentFavorite", "fun isTorrentFavorite")) and 'entry.favoriteScope == "torrent"' in main and 'else "play")' in main and 'Text(if (torrentFavorite) "\u5df2\u6536\u85cf\u89e3\u6790\u7ed3\u679c" else "\u6536\u85cf\u89e3\u6790\u7ed3\u679c")' in player and "torrentParseResultFavoriteIsDistinctAndReopensInParseMode" in read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt"),
}
live_store=read("live/src/main/java/com/omniplayer/live/source/IptvStore.kt")
live_parser=read("live/src/main/java/com/omniplayer/live/source/IptvM3uParser.kt")
live_activity=read("live/src/main/java/com/omniplayer/live/channels/IptvActivity.kt")
live_settings=read("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt")
magnet_settings=read("magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt")
network_settings=read("network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt")
shared_cards=read("core/src/main/java/com/omniplayer/core/ui/OmniActions.kt")
checks.update({
    "legacy IPTV cache XML is migrated before Android loads SharedPreferences": "private fun ensureLegacyPlaylistCacheMigrated" in live_store and "fun migrateLegacyPlaylistCacheXml(context: Context, preferenceFile: java.io.File)" in live_store and "parser.nextText()" in live_store and "legacyPlaylistPreferenceXmlIsStreamedToFilesAndRemovedFromPreferenceXml" in read("app/src/androidTest/java/com/omniplayer/IptvPlaylistParserTest.kt") and "ensureLegacyPlaylistCacheMigrated(context)" in live_store.split("fun sources(context:", 1)[1].split("fun saveSources", 1)[0] and live_store.split("fun sources(context:", 1)[1].split("fun saveSources", 1)[0].index("ensureLegacyPlaylistCacheMigrated(context)") < live_store.split("fun sources(context:", 1)[1].split("fun saveSources", 1)[0].index("getSharedPreferences"),
    "large IPTV playlist cache is file-backed and removed from SharedPreferences": "iptv-playlists" in live_store and "prefs.edit().remove(key).apply()" in live_store and "savePlaylist(context, target.url, parsed)" in live_activity,
    "IPTV fetch, parse and cache failures are caught off the UI thread": "runCatching {" in live_activity and "IptvPlaylistRepository.fetch(target.url)" in live_activity and "IptvStore.parseM3u(body, target.name)" in live_activity and "onFailure { if (request == playlistRequest) error" in live_activity and "IptvStore.cachedPlaylist(context, it.url)" in live_activity,
    "channel connection probes have a shared concurrency limit": "Semaphore(3)" in live_activity and live_activity.count("speedSemaphore.withPermit { measureConnection(channel.url) }") >= 2,
    "M3U parsing is isolated and oversized playlists fail with a channel limit": "IptvM3uParser.parse(text)" in live_store and "MAX_CHANNELS = 50_000" in live_parser and r"\u76f4\u64ad\u6e90\u9891\u9053\u8d85\u8fc7 $MAX_CHANNELS" in live_parser,
    "website, IPTV and magnet setting lists share the same management card": "OmniManagedEntryCard" in shared_cards and "OmniManagedEntryCard" in network_settings and "OmniManagedEntryCard" in live_settings and "OmniManagedEntryCard" in magnet_settings,
    "search expiry is ignored while player Activity covers the results": "lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)" in main,
})
for name,passed in checks.items(): print(("PASS" if passed else "FAIL")+"\t"+name)
failed=[name for name,passed in checks.items() if not passed]
if failed: raise SystemExit("Failed checks: "+"; ".join(failed))
