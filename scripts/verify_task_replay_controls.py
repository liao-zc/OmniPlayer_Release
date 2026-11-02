"""Regression checks for download toggling, task controls, and completed-cache reuse."""
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
library = read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
search = read("app/src/main/assets/magnet-search.js")

resume_body = tasks.split("fun resume(task: TorrentTask) {", 1)[1].split("fun deleteFiles", 1)[0]
stop_body = tasks.split("fun stopDownload(task: TorrentTask) {", 1)[1].split("fun pause(task: TorrentTask)", 1)[0]
checks = {
    "home has no local-video entry": "本地视频" not in main and "LocalMediaActivity::class.java" not in main,
    "download action toggles off and on with task state":
        "if (current.download) TorrentTasks.stopDownload(current)" in player
        and "task.download = false" in stop_body
        and "task.download = true" in tasks.split("fun download(task: TorrentTask)", 1)[1].split("fun stopDownload", 1)[0]
        and "current.download) Color(0xFFE53935)" in player,
    "stopping a download retains partial bytes and does not mark the task cancelled":
        "task.cancelled = false" in stop_body
        and "task.retainedCache = task.files.any" in stop_body
        and "LibraryStore.removeDownload(context, task.source)" in stop_body
        and "cancel(task" not in stop_body,
    "a paused stream continues while download mode is removed":
        "task.paused = !task.streaming" in stop_body
        and "if (task.paused) task.engine?.pause()" in stop_body,
    "task list exposes exactly one pause or resume action based on task state":
        "if (task.paused) TorrentTasks.resume(task) else TorrentTasks.pause(task)" in library
        and "if (task.paused) Icons.Default.PlayArrow else Icons.Default.Pause" in library,
    "completed cache reopen skips service startup and peer reannounce":
        "if (task.complete && allWantedFilesPresent(task))" in resume_body
        and resume_body.index("if (task.complete && allWantedFilesPresent(task))") < resume_body.index("startForegroundService")
        and "if (!task.queued && !task.complete) resumeEngine(task)" in resume_body,
    "second playback chooses a verified local file":
        "StoredVideos.verifiedLocalFile(current, candidate) != null" in player
        and "if (verifiedLocalFile) DefaultDataSource.Factory(this)" in player
        and "it.length() >= file.size" in stored,
    "dobt and other sources discover page links across all pagination groups":
        "[...document.querySelectorAll(pagerSelector)]" in search
        and "pagers.flatMap(node=>[...node.querySelectorAll('a[href]')]" in search
        and "共\\s*)(\\d+)\\s*页" in search
        and "inPager(a)" in search,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)

out = ROOT / "manual-shots" / "task-replay-controls-verification.json"
out.parent.mkdir(exist_ok=True)
out.write_text(json.dumps([{"check": name, "passed": passed} for name, passed in checks.items()], ensure_ascii=False, indent=2), encoding="utf-8")
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
