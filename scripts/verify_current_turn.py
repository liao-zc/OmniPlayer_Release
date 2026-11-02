from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
updater = read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
receiver = read("core/src/main/java/com/omniplayer/core/update/UpdateReceivers.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
library = read("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
managed = read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
ui_helper = read("scripts/capture_usage_screenshots.py")

checks = {
    "shared emulator UI helper waits through transient system ANR dialog": "def dismiss_system_anr(tree: ET.Element) -> bool:" in ui_helper and '"android:id/aerr_wait"' in ui_helper and "dismiss_system_anr(tree)" in ui_helper,
    "magnet settings opens the magnet-only section": 'putExtra("section", "magnet")' in main,
    "global settings remains reachable from home": 'putExtra("section", "menu")' in main,
    "home tab survives activity recreation": "var selectedTab by rememberSaveable" in main,
    "home cards use a landscape row": 'if (landscape) Row(Modifier.weight(1f).fillMaxWidth()' in main,
    "player controls are not reset visible on every AndroidView update": "if (player != null && !floating) overlay.visibility = View.VISIBLE" not in player,
    "released stale view does not clear the active overlay": "if (activeOverlay === releasedOverlay) activeOverlay = null" in player,
    "media metadata is cached by source during UI refresh": "private fun mediaFactsFor(source: String, task: TorrentTask, file: TaskFile)" in player and "MediaFacts.save(this,link" not in player,
    "update invokes the Android package installer": "Intent(Intent.ACTION_INSTALL_PACKAGE)" in updater and "FLAG_GRANT_READ_URI_PERMISSION" in updater,
    "package replacement removes matching APK and relaunches": 'installedVersion.removePrefix("v") == apkVersion.removePrefix("v")' in receiver and "context.startActivity(launch)" in receiver,
    "second playback uses only complete verified files from cache or download folders": "StoredVideos.verifiedLocalFile(current, candidate) != null" in player and "distinctBy { runCatching { it.canonicalPath }" in stored and "it.length() >= file.size" in stored,
    "completed local playback can start while its torrent is paused or queued": "completeLocalFile != null || torrentReadyForStream" in player and "current.destination == null && current.files.isNotEmpty()" not in player,
    "fullscreen player has no redundant top-left return arrow": 'if (fullscreen && !floating)' not in player and "BackHandler(enabled = fullscreen && !floating)" in player,
    "download list order is stable by first download timestamp": "sortedWith(compareBy<LibraryEntry> { it.time }.thenBy { it.source })" in library and 'put("downloadCreatedAt", it.downloadCreatedAt)' in tasks and "if (task.downloadCreatedAt <= 0L) task.downloadCreatedAt = System.currentTimeMillis()" in tasks,
    "download/cache rows show only name, completed size, total size, percent, speed": '"${entry.title}  ${compactBytes(entry.downloadedBytes)}/${compactBytes(entry.totalBytes)}  ${percent}%  ${compactRate(currentRate)}"' in managed and 'if (!compactTask) Text(entry.status' in managed and "TorrentTasks.tasks[it]?.payloadRate" in managed,
    "storage folder chooser provides in-app parent and cancel actions": "‹ 返回上级" in settings and 'Text("取消")' in settings and "BackHandler(enabled = showFolderChooser)" in settings and 'Text("选择此文件夹")' in settings,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)

failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
