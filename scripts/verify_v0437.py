"""Static acceptance checks for the v0.4.37 player and task cleanup changes."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
live = read("live/src/main/java/com/omniplayer/live/channels/IptvActivity.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
managed = read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
peer_pool = read("magnet/src/main/java/com/omniplayer/magnet/engine/PeerPool.kt")
history = read("magnet/src/main/java/com/omniplayer/magnet/library/HistoryStore.kt")
build = read("app/build.gradle.kts")
workflow = read(".github/workflows/library.yml")
test = read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt")
requirements = read("scripts/build_requirements_workbook.ps1")

version_code = __import__("re").search(r"versionCode\s*=\s*(\d+)", build)
version_name = __import__("re").search(r'versionName\s*=\s*"(\d+\.\d+\.\d+)"', build)
checks = {
    "release version remains at or beyond v0.4.37 baseline": bool(version_code and int(version_code.group(1)) >= 78 and version_name and tuple(map(int, version_name.group(1).split("."))) >= (0, 4, 37)),
    "magnet home title is bold and matches live title style": 'Text(if (selectedTab == "搜索结果") "搜索结果" else "磁力播放", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)' in main and 'TopAppBar(' in live and 'title = { Text("电视直播", fontWeight = FontWeight.Bold) }' in live,
    "global settings title is bold and uses titleLarge": 'else -> "设置" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)' in settings,
    "magnet settings action is a gear icon and retains magnet section": 'Icon(Icons.Default.Settings, contentDescription = "磁播设置")' in main and 'putExtra("section", "magnet")' in main,
    "global update remains in software information without duplicate menu shortcut": 'if (section == "menu") TextButton(onClick = { section = "about" })' not in settings and 'section = "about"' in settings and 'updateStatus' in settings,
    "same playback failure is rendered once": 'entry.status.isNotBlank() && entry.status != entry.unplayableReason' in managed and 'if (!compactTask && entry.unplayableReason.isNotBlank()) Text(entry.unplayableReason' in managed,
    "deleting the final selected file escalates to full task cleanup": 'selectedFiles.all { it in indices }' in stored and 'if (deleteData) {' in stored and 'if (removesAllSelectedFiles) TorrentTasks.cancel(task, true)' in stored,
    "full task cleanup removes folder and private torrent metadata": 'folder.deleteRecursively()' in tasks and 'File(context.filesDir, "${task.id}.torrent")' in tasks and 'metadata.delete()' in tasks,
    "full task cleanup removes peer cache and download history": 'PeerPool.remove(context, task.id)' in tasks and 'HistoryStore.removeTaskDownloads(context, task.id)' in tasks and 'remove("peers-$id")' in peer_pool and 'fun removeTaskDownloads' in history,
    "instrumentation verifies files and persistent task data disappear": 'deletingLastSelectedFileRemovesTaskFolderTorrentMetadataPeerCacheAndDownloadHistory' in test and 'HistoryStore.read(context, "下载").none' in test,
    "workbook maps all six changes to dedicated CI groups": all(f"CI-{number}" in requirements for number in range(40, 46)) and all(f"M{number}|" in requirements for number in range(23, 28)) and "G16|产品与通用|设置标题样式|" in requirements,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
print(f"PASS | {len(checks)} v0.4.37 baseline static acceptance checks")
