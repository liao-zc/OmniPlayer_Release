#!/usr/bin/env python3
"""Static regression checks for the resumable Android update/install flow."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8")
updater = read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
service = read("core/src/main/java/com/omniplayer/core/update/UpdateTransferService.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
receiver = read("core/src/main/java/com/omniplayer/core/update/UpdateReceivers.kt")
manifest = read("app/src/main/AndroidManifest.xml") + read("core/src/main/AndroidManifest.xml")
instrumentation = read("app/src/androidTest/java/com/omniplayer/UpdateInstallReconcileTest.kt")
checks = {
    "range resume": 'setRequestProperty("Range", "bytes=$offset-")' in service and 'target.name + ".part"' in service,
    "partial retained on pause/failure": 'update-state", "paused"' in updater and 'update-state", "failed"' in service,
    "download completion enters installer flow": 'pending-update-apk' in service and 'ACTION_INSTALL_PACKAGE' in updater,
    "completed package reused": 'if (apk.isFile && apk.length() > 0L' in updater,
    "installed version reconciles and removes stale installer": 'reconcileInstalledUpdate(activity)' in updater and 'compareVersions(installedVersion, targetVersion) < 0' in updater and 'remove("pending-update-apk")' in updater and 'putString("update-state", "installed")' in updater,
    "installed version can be derived from persisted APK filename": r'OmniPlayer-([0-9]+(?:\\.[0-9]+)+)' in updater,
    "already installed package cannot reopen installer": 'compareVersions(installedVersion(context), targetVersion) >= 0' in updater and 'reconcileInstalledUpdate(context)' in updater,
    "package replacement invokes same reconciliation": 'AppUpdater.reconcileInstalledUpdate(context)' in receiver,
    "instrumentation covers installed and newer target versions": 'alreadyInstalledVersionClearsInstallerAndSuppressesRepeatPrompt' in instrumentation and 'newerTargetKeepsReadyInstallerForUserConfirmation' in instrumentation,
    "background relaunch has tap notification fallback": 'UpdateInstallNotice.show(context)' in receiver and 'PendingIntent.getActivity' in receiver,
    "update notification cleared on app launch": 'UpdateInstallNotice.clear(this)' in main,
    "install unknown-source permission handled": 'ACTION_MANAGE_UNKNOWN_APP_SOURCES' in updater,
    "update transfer foreground service declared": '.core.UpdateTransferService' in manifest and 'FOREGROUND_SERVICE_DATA_SYNC' in manifest,
    "installed state hides install prompt": 'if (updateState == "ready")' in settings and 'putString("update-state", "installed")' in updater,
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(f"{'PASS' if ok else 'FAIL'} {name}")
if failed:
    raise SystemExit(f"Update flow checks failed: {', '.join(failed)}")
print(f"Update flow checks passed: {len(checks)}/{len(checks)}")
