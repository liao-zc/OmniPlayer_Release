"""Regression checks for completed-cache playback, peer shutdown, and adaptive screens."""
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
managed = read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
task_card = read("core/src/main/java/com/omniplayer/core/ui/DownloadTaskCard.kt")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
live = read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
manifests = [
    read("app/src/main/AndroidManifest.xml"),
    read("magnet/src/main/AndroidManifest.xml"),
    read("live/src/main/AndroidManifest.xml"),
]
inline_file_card = player.split("activeFile?.let { file ->", 1)[1].split("if (current.files.isNotEmpty())", 1)[0]

checks = {
    "completed cached files are selected for disk playback before torrent streaming":
        "StoredVideos.verifiedLocalFile(current, candidate) != null" in player
        and "completeLocalFile != null || torrentReadyForStream" in player
        and "if (verifiedLocalFile) DefaultDataSource.Factory(this)" in player,
    "persisted completed selected files can be reopened from their local copy":
        "task.complete && file.index in task.selected" in stored
        and "it.length() >= file.size" in stored
        and "val verifiedBytes = if (task.complete && file.index in task.selected) file.size else file.done" in player,
    "completed cache stops per-torrent peer activity and clears displayed peer counters":
        "if (task.complete)" in tasks
        and "handle.pause()" in tasks
        and "ticks % 60 == 0 && !task.complete" in tasks
        and "ticks % reconnectTicks == 0" in tasks
        and "!task.complete && task.payloadRate < 1024" in tasks
        and "task.peers = 0" in tasks
        and "task.connectionCount = 0" in tasks
        and '.put("complete", current.complete)' in player,
    "selecting another unfinished file resumes the torrent session":
        "if (!task.complete && !task.paused && !task.queued) resumeEngine(task)" in tasks,
    "player page has one compact cache coverage line and no duplicate title heading":
        "CacheCoverageView(context)" in player and "view.submit(coverage" in player
        and "LinearProgressIndicator" not in inline_file_card
        and "Text(title, maxLines = 1, style = MaterialTheme.typography.titleLarge)" not in player,
    "resource status card is compact and uses retry/diagnostic actions without another bar":
        "compactStatus" in player
        and "Icons.Default.Refresh" in player
        and "Icons.Default.Wifi" in player
        and "Modifier.size(36.dp)" in player
        and "current.total).coerceIn(0f, 1f)" not in player,
    "download state uses one control and derives color from the shared active state":
        "Icons.Default.Download" in player
        and "val downloadingTask = TorrentTasks.isDownloading(current)" in player
        and "tint = if (downloadingTask && !applyingSelection) Color(0xFFE53935) else Color(0xFF263238)" in player,
    "task rows can stop, continue and explicitly start downloads with shared state color":
        "TorrentTasks.isDownloading(resolved) -> TorrentTasks.stopDownload(resolved)" in managed
        and "resolved.download && (resolved.paused || resolved.queued) -> TorrentTasks.resume(resolved)" in managed
        and "else -> TorrentTasks.download(resolved)" in managed
        and "onPauseResume = {" in managed and "Icons.Default.Download" in task_card
        and "tint = if (active) Color(0xFFE53935)" in task_card,
    "Media3 seek discontinuities reprioritize the torrent stream from the new playback position":
        "override fun onPositionDiscontinuity(" in player
        and "reason == Player.DISCONTINUITY_REASON_SEEK" in player
        and "TorrentTasks.prioritizeSeek(task, newPosition.positionMs, media.duration.coerceAtLeast(0L))" in player,
    "home and live playback layouts respond to current configuration":
        "LocalConfiguration.current.orientation" in main
        and "configuration.orientation" in live
        and "onConfigurationChanged" in player,
    "activities do not pin app screens to portrait or landscape":
        all("android:screenOrientation" not in manifest for manifest in manifests)
        and "requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE" in player,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)

out_dir = ROOT / "manual-shots"
out_dir.mkdir(exist_ok=True)
(out_dir / "cache-replay-rotation-verification.json").write_text(
    json.dumps([{"check": name, "passed": passed} for name, passed in checks.items()], ensure_ascii=False, indent=2),
    encoding="utf-8",
)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
