"""Regression checks for download toggles, deletion semantics, task controls, and cache reuse."""
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
library = read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
search = read("app/src/main/assets/magnet-search.js")
resume_body = tasks.split("fun resume(task: TorrentTask) {", 1)[1].split("fun deleteFiles", 1)[0]
obtain_body = tasks.split("fun obtain(c: Context, raw: String, title: String, download: Boolean): TorrentTask {", 1)[1].split("fun taskIdForSource", 1)[0]
stop_body = tasks.split("fun stopDownload(task: TorrentTask) {", 1)[1].split("fun pause(task: TorrentTask)", 1)[0]
checks = {
    "home has no local-video entry": "LocalMediaActivity::class.java" not in main,
    "download toggle distinguishes completed data from partial stop": "TorrentTasks.hasCompleteStoredData(current)" in player and "else TorrentTasks.stopDownload(current)" in player and "task.download = false" in stop_body and "task.download = true" in tasks.split("fun download(task: TorrentTask)", 1)[1].split("fun stopDownload", 1)[0],
    "stopping an incomplete download retains partial bytes": "task.cancelled = false" in stop_body and "task.retainedCache = task.files.any" in stop_body and "LibraryStore.removeDownload(context, task.source)" in stop_body and "cancel(task" not in stop_body,
    "paused stream continues when download mode is removed": "task.paused = !task.streaming" in stop_body and "if (task.paused) task.engine?.pause()" in stop_body,
    "cache toggle offers deletion for completed data": "if (current.retainedCache)" in player and "if (TorrentTasks.hasCompleteStoredData(current))" in player and "else if (!current.download) TorrentTasks.unretainCache(current)" in player,
    "completed-data deletion is confirmed and favorite remains": "deleteFromToggle" in player and "deleteFromToggle) \"删除已完成文件？\"" in player and "收藏记录会保留" in player and "TorrentTasks.cancel(current, true)" in player,
    "completion check verifies selected bytes exist at declared size": "fun hasCompleteStoredData(task: TorrentTask): Boolean = allWantedFilesPresent(task)" in tasks and "wanted.all { file ->" in tasks and "it.isFile && it.length() >= file.size" in tasks and "file.done >= file.size && file.size > 0L" in tasks,
    "task list exposes one pause or resume action based on state": "if (isPaused) TorrentTasks.resume(resolved) else TorrentTasks.pause(resolved)" in library and "Icons.Default.PlayArrow else Icons.Default.Pause" in library,
    "persisted tasks expose pause/resume and aligned labels": "if (compactTask) {" in library and "TorrentTasks.obtain(context, entry.source, entry.title" in library and "val taskId = TorrentTasks.taskIdForSource(entry.source)" in library and "Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically)" in library,
    "completed cache reopen checks verified disk before service startup": "if (allWantedFilesPresent(task))" in obtain_body and obtain_body.index("if (allWantedFilesPresent(task))") < obtain_body.index("startForegroundService(service)") and "if (task.complete && allWantedFilesPresent(task))" in resume_body and "if (!task.queued && !task.complete) resumeEngine(task)" in resume_body,
    "second playback chooses a verified local file": "StoredVideos.verifiedLocalFile(current, candidate) != null" in player and "if (verifiedLocalFile) DefaultDataSource.Factory(this)" in player and "it.length() >= file.size" in stored,
    "dobt and clg pagination follows source pages": "function inPager(a)" in search and "[...document.querySelectorAll('a[href]')].filter(inPager)" in search and "mg\\.dobt\\.cc|clg63\\.top" in search and "next?Math.max(visibleLastPage,current+1)" in search,
}
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
out = ROOT / "manual-shots" / "task-replay-controls-verification.json"
out.parent.mkdir(exist_ok=True)
out.write_text(json.dumps([{"check": name, "passed": passed} for name, passed in checks.items()], ensure_ascii=False, indent=2), encoding="utf-8")
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))