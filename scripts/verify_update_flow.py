#!/usr/bin/env python3
"""Static regression checks for the durable Android update/install flow."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
updater = (ROOT / "core/src/main/java/com/omniplayer/core/update/AppUpdater.kt").read_text(encoding="utf-8")
service = (ROOT / "core/src/main/java/com/omniplayer/core/update/UpdateTransferService.kt").read_text(encoding="utf-8")
settings = (ROOT / "app/src/main/java/com/omniplayer/settings/SettingsActivity.kt").read_text(encoding="utf-8")
main = (ROOT / "app/src/main/java/com/omniplayer/MainActivity.kt").read_text(encoding="utf-8")
receiver = (ROOT / "core/src/main/java/com/omniplayer/core/update/UpdateReceivers.kt").read_text(encoding="utf-8")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8") + (ROOT / "core/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
checks = {
    "range resume": 'setRequestProperty("Range", "bytes=$offset-")' in service and 'target.name + ".part"' in service,
    "partial retained on pause/failure": 'update-state", "paused"' in updater and 'update-state", "failed"' in service,
    "download completion enters installer flow": 'pending-update-apk' in service and 'ACTION_INSTALL_PACKAGE' in updater,
    "completed package reused": 'if (apk.isFile && apk.length() > 0L' in updater,
    "version checked before APK cleanup": 'installedVersion.removePrefix("v") == apkVersion.removePrefix("v")' in receiver and 'java.io.File(path).delete()' in receiver,
    "background relaunch has tap notification fallback": 'UpdateInstallNotice.show(context)' in receiver and 'PendingIntent.getActivity' in receiver,
    "update notification cleared on app launch": 'UpdateInstallNotice.clear(this)' in main,
    "install unknown-source permission handled": 'ACTION_MANAGE_UNKNOWN_APP_SOURCES' in updater,
    "update transfer foreground service declared": '.core.UpdateTransferService' in manifest and 'FOREGROUND_SERVICE_DATA_SYNC' in manifest,
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(f"{'PASS' if ok else 'FAIL'} {name}")
if failed:
    raise SystemExit(f"Update flow checks failed: {', '.join(failed)}")
print(f"Update flow checks passed: {len(checks)}/{len(checks)}")

