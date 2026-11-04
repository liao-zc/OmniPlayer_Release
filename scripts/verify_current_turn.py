from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]

def read(path):
    return (ROOT / path).read_text(encoding="utf-8")

main=read("app/src/main/java/com/omniplayer/MainActivity.kt")
player=read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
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
    "uninstall persistence prompts for shared file access and restores the saved roots": "retention-access-prompt-dismissed" in main and "ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION" in main and "UserDataBackup.restoreIfNeeded(this@MainActivity)" in main and "withContext(Dispatchers.IO)" in main and "TorrentTasks.migrateStorageRoots(this)" in main,
    "home tab survives activity recreation": "var selectedTab by rememberSaveable" in main,
    "home cards use landscape row": 'if (landscape) Row(Modifier.weight(1f).fillMaxWidth()' in main,
    "player controls are not reset visible on every AndroidView update": "if (player != null && !floating) overlay.visibility = View.VISIBLE" not in player,
    "released stale view does not clear active overlay": "if (activeOverlay === releasedOverlay) activeOverlay = null" in player,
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
    "downloaded piece marks render on the existing seek bar and show current download rate": "R.id.player_cache_coverage" in player and "coverage, f.size" in player and "下载 ${bytes(t?.payloadRate?.toLong() ?: 0L)}/秒" in player and "CacheCoverageTrack(" not in player,
    "player control icons are slightly larger while preserving touch targets": all('android:padding="10dp"' in read(p) for p in ["magnet/src/main/res/layout/player_controls.xml", "magnet/src/main/res/layout/player_overlay_controls.xml"]) and "android:layout_height=\"44dp\"" in read("magnet/src/main/res/layout/player_controls.xml"),
    "deletions invalidate the sorted snapshot for both single and bulk refreshes": "val entrySnapshot = entries.toList()" in managed and "remember(entrySnapshot, sortField, descending)" in managed and "onRefresh()" in managed and "StoredVideos.delete(context, kind, selected, deleteData)" in managed,
    "download task arrow icon uses color for state and remains actionable" : "imageVector = Icons.Default.Download" in managed and "isDownloading" in managed and "tint = if (isDownloading) Color(0xFFE53935) else Color.Black" in managed and "if (resolved.paused) TorrentTasks.resume(resolved) else TorrentTasks.pause(resolved)" in managed and "Icons.Default.Pause" not in managed,
    "completed cache reopen skips foreground service startup": "if (allWantedFilesPresent(task))" in tasks and tasks.index("if (allWantedFilesPresent(task))") < tasks.index("startForegroundService(service)", tasks.index("fun obtain(")),
    "storage picker has app back/cancel and system back": "BackHandler(enabled = showFolderChooser)" in settings,
    "live controls are fitted to the visible video bounds and below video text": "BoxWithConstraints(modifier = if (fullScreen) Modifier.fillMaxSize().align(Alignment.Center) else Modifier.padding(top = videoTop).fillMaxWidth().height(videoHeight)" in live_player and "LiveVideoLayoutPolicy.fit(maxWidth.value, maxHeight.value, videoAspectRatio)" in live_player and "Modifier.align(Alignment.BottomCenter)" in live_player and "channelListTop = videoTop + videoHeight + 8.dp" in live_player,
    "MJF engine removed and legacy selection migrated": "mjf2020.com" not in search_ui and 'filterNot { it.homepage.contains("mjf2020.com", true) }' in engine_store and "hadRemovedEngine" in engine_store and "migratedDefault" in engine_store,
    "background swatches render configured fill with a visible outline": "Color(argb.toInt())" in display and "backgroundColor(value)" in display and "drawCircle(DisplaySettings.backgroundColor(value))" in display and "Color(0xFF667085)" in display,
    "font import prompt supports return/cancel before picker": 'OutlinedButton(onClick={showImportPrompt=true})' in display and "if (showImportPrompt) AlertDialog(" in display and "onDismissRequest={showImportPrompt=false}" in display and "dismissButton={TextButton(onClick={showImportPrompt=false})" in display and "onImport()" in display,
    "display and search migration instrumentation tests are present": "previewSwatchColorMatchesConfiguredThemeColorExactly" in read("app/src/androidTest/java/com/omniplayer/DisplaySettingsColorTest.kt") and "removesLegacyMjfEngineAndMigratesSelectedDefault" in read("app/src/androidTest/java/com/omniplayer/SearchEngineStoreTest.kt"),
}
for name,passed in checks.items(): print(("PASS" if passed else "FAIL")+"\t"+name)
failed=[name for name,passed in checks.items() if not passed]
if failed: raise SystemExit("Failed checks: "+"; ".join(failed))
