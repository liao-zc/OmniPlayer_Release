"""Static acceptance checks for startup responsiveness and immediate task deletion in v0.4.37."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


application = read("app/src/main/java/com/omniplayer/OmniPlayerApplication.kt")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
storage = read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt")
backup = read("core/src/main/java/com/omniplayer/core/preferences/UserDataBackup.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
library = read("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
instrumentation = read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt")
matrix = read("scripts/build_requirements_workbook.ps1")
workflow = read(".github/workflows/library.yml")
ci_plan = read("scripts/ci_plan.py")

checks = {
    "large imported-file restore and root migration run on a background storage worker": "omni-storage-maintenance" in application and "backgroundScope.launch" in application and "awaitStorageBootstrap" in application,
    "small preference backup restores before Activity can cache stale values": "UserDataBackup.restorePreferencesIfNeeded(this)" in application and application.index("restorePreferencesIfNeeded") < application.index("backgroundScope.launch"),
    "activity-stop backup no longer copies files on the UI thread": "backgroundScope.launch" in application and "UserDataBackup.snapshot(this@OmniPlayerApplication)" in application,
    "home stays available while storage and task restore run in background": "LaunchedEffect(Unit)" in main and "awaitStorageBootstrap()" in main and "initializeTorrentTasks()" in main and "startupReady = true" in main and "正在准备媒体库" not in main and "BackHandler(enabled = !startupReady)" not in main,
    "root migration serializes duplicate callers and retries when shared-storage access changes": "relocateRootOnce" in storage and "synchronized(failedRootMoves)" in storage and "shared-access=$access" in storage,
    "settings resume performs backup and root migration on IO": "withContext(Dispatchers.IO)" in settings and "UserDataBackup.restoreIfNeeded" in settings,
    "task deletion removes rows immediately and blocks polling from restoring deleting files": "removeTaskDownloads(context, task.id)" in tasks and "deletingFiles = task.deletingFiles + deleting" in tasks and "it.index !in task.deletingFiles" in stored,
    "deleting-file failure clears the pending marker so the task can recover": "task.deletingFiles = task.deletingFiles - deleting" in tasks and "删除失败" in tasks,
    "instrumentation covers repeated player exits, activity recreation, and immediate task row refresh": "repeatedPlayerExitAndHomeRecreationRemainInteractive" in instrumentation and "deletedDownloadIsRemovedBeforeTaskCleanupAndCannotBeRestoredByRefresh" in instrumentation,
    "requirements and scoped CI plan map the lifecycle and deletion regressions": "CI-36" in matrix and "CI-37" in matrix and "CI-38" in matrix and "CI-39" in matrix and "scripts/verify_v0435.py" in ci_plan and "LifecycleAndTaskDeletionTest" in ci_plan,
    "release version advances": int(__import__("re").search(r"versionCode\s*=\s*(\d+)", read("app/build.gradle.kts")).group(1)) >= 78 and tuple(map(int, __import__("re").search(r'versionName\s*=\s*"(\d+\.\d+\.\d+)"', read("app/build.gradle.kts")).group(1).split("."))) >= (0, 4, 37),
}

failed = []
for name, passed in checks.items():
    print(f"{'PASS' if passed else 'FAIL'} | {name}")
    if not passed:
        failed.append(name)
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
print(f"PASS | {len(checks)} v0.4.37 baseline static acceptance checks")
