"""Regression checks for download-only task management and local replay behavior."""
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
library_ui = read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
library = read("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
search_ui = read("magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt")
settings_store = read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt")
checks = {
    "home has no local-video entry": "LocalMediaActivity::class.java" not in main,
    "magnet settings expose one download directory and no separate cache controls": "下载目录（绝对路径）" in settings and "缓存目录" not in settings and "最大缓存任务数量" not in settings,
    "search has only the download action": "下载 / 缓存" not in search_ui,
    "player uses download/stop control": "TorrentTasks.stopDownload(current)" in player and "TorrentTasks.download(current)" in player and "Icons.Default.Download" in player,
    "stopping transfer retains partial bytes": "task.retainedCache = task.files.any" in tasks and "LibraryStore.removeDownload(context, task.source)" not in tasks.split("fun stopDownload(task: TorrentTask)", 1)[1].split("fun pause(task: TorrentTask)", 1)[0] and "LibraryStore.updateDownload(context, task.title, task.source, task.status, task.done, task.total)" in tasks.split("fun stopDownload(task: TorrentTask)", 1)[1].split("fun pause(task: TorrentTask)", 1)[0],
    "task rows stop, continue and start the same shared download state": "TorrentTasks.isDownloading(resolved) -> TorrentTasks.stopDownload(resolved)" in library_ui and "resolved.download && (resolved.paused || resolved.queued) -> TorrentTasks.resume(resolved)" in library_ui and "else -> TorrentTasks.download(resolved)" in library_ui and "Icons.Default.Download" in library_ui and "tint = if (isDownloading) Color(0xFFE53935) else Color.Black" in library_ui and "TorrentTasks.isDownloading(current)" in player,
    "task rows have all four sortable fields": all(value in read("magnet/src/main/java/com/omniplayer/magnet/library/TaskListSortPolicy.kt") for value in ("NAME", "SIZE", "TIME", "SPEED")),
    "delete-data choice starts selected and can be cleared": "var deleteData by remember { mutableStateOf(true) }" in library_ui and "Checkbox(deleteData, { deleteData = it })" in library_ui,
    "historical playback data migrates into download entries": "migrateCachesToDownloads" in library and "write(context, DOWNLOADS" in library and "LibraryStore.migrateCachesToDownloads" in main,
    "default media directory uses OmniPlayer Downloads": 'getExternalFilesDir(null) ?: c.filesDir' in settings_store and '"Downloads"' in settings_store,
    "complete local file is reused without torrent playback": "StoredVideos.verifiedLocalFile(current, candidate) != null" in player and "if (verifiedLocalFile) DefaultDataSource.Factory(this)" in player and "it.length() >= file.size" in stored,
    "download rows and data are removed only on explicit delete confirmation": "TorrentTasks.cancel(current, true)" in player and "if (delete)" in tasks and "task.deleteQueued = true" in tasks and "LibraryStore.removeTaskDownloads(context, task.id)" in tasks,
}
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
out = ROOT / "manual-shots" / "task-replay-controls-verification.json"
out.parent.mkdir(exist_ok=True)
out.write_text(json.dumps([{"check": name, "passed": passed} for name, passed in checks.items()], ensure_ascii=False, indent=2), encoding="utf-8")
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))