from pathlib import Path

root = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (root / path).read_text(encoding="utf-8")

manifest = read("app/src/main/AndroidManifest.xml")
app_gradle = read("app/build.gradle.kts")
store = read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt")
backup = read("core/src/main/java/com/omniplayer/core/preferences/UserDataBackup.kt")
application = read("app/src/main/java/com/omniplayer/OmniPlayerApplication.kt")
main_activity = read("app/src/main/java/com/omniplayer/MainActivity.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
updater = read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
instrumentation = read("app/src/androidTest/java/com/omniplayer/UserDataRetentionTest.kt")
install_probe = read("app/src/androidTest/java/com/omniplayer/UserDataInstallProbeTest.kt")
uninstall_script = read("scripts/verify_uninstall_reinstall.sh")
workflow = read(".github/workflows/library.yml")
android_runner = read("scripts/run_android_regressions.sh")
legacy_rules = read("app/src/main/res/xml/backup_rules.xml")
modern_rules = read("app/src/main/res/xml/data_extraction_rules.xml")

checks = {
    "stable package id and release signing remain configured": 'applicationId = "com.freemangnetplayer"' in app_gradle and 'buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("fmp")' in app_gradle and 'buildTypes.getByName("release").signingConfig = signingConfigs.getByName("fmp")' in app_gradle,
    "Android auto backup retains preferences and imported config on reinstall": 'android:allowBackup="true"' in manifest and 'android:fullBackupContent="@xml/backup_rules"' in manifest and 'android:dataExtractionRules="@xml/data_extraction_rules"' in manifest and 'domain="sharedpref" path="."' in legacy_rules and modern_rules.count('domain="sharedpref" path="."') == 2 and 'path="iptv-sources/"' in legacy_rules and modern_rules.count('path="iptv-sources/"') == 2,
    "torrent media roots use a persistent Android/media OmniPlayer folder when access is granted": "Environment.isExternalStorageManager()" in store and 'File(Environment.getExternalStorageDirectory(), "Android/media")' in store and "externalMediaDirs.firstOrNull()" in store and "Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED" in store and 'if (download) "Downloads" else "Cache"' in store and "OmniPlayer" in store and "relocateRootOnce(legacy, durable)" in store,
    "existing persisted task paths rebase after media migration": "durableTaskPath(c, row.getString(\"folder\"))" in tasks and '?.let { SettingsStore.durableTaskPath(c, it) }' in tasks and "putString(key, durable.absolutePath)" in store,
    "preferences and imported files restore before feature initialization and snapshot on app exit": 'android:name=".OmniPlayerApplication"' in manifest and "SettingsStore.root(this@OmniPlayerApplication, download = true)" in application and "UserDataBackup.restorePreferencesIfNeeded(this)" in application and application.index("UserDataBackup.restorePreferencesIfNeeded") < application.index("backgroundScope.launch") and "UserDataBackup.restoreIfNeeded(this@OmniPlayerApplication)" in application and "UserDataBackup.snapshot(this@OmniPlayerApplication)" in application and "UserDataBackup.snapshot(context)" in updater and 'File(sourceRoot, "custom-font.ttf")' in backup and 'File(sourceRoot, "iptv-sources")' in backup and "retention-access-prompt-dismissed" in main_activity and "TorrentTasks.initialize(this)" in main_activity and "backgroundScope.launch" in application and "storageDispatcher" in application and "storageBootstrap.complete(Unit)" in application,
    "uninstall recovery data is stored in the shared persistent OmniPlayer folder": "Environment.isExternalStorageManager()" in backup and "getExternalStorageDirectory()" in backup and "OmniPlayer/Recovery/shared_prefs" in backup,
    "CI grants shared storage access before the uninstall and reinstall probe": "appops set" in uninstall_script,
    "updater cleanup is limited to stale installer APK files": "apk.delete()" in updater and "deleteRecursively" not in updater and "SettingsStore.root" not in updater,
    "CI instrumentation covers folder migration and preference restore": "defaultBtFoldersAreOutsideAppPrivateExternalFiles" in instrumentation and "cacheAndDownloadFoldersMoveWithoutLosingTheirContents" in instrumentation and "preferenceSnapshotRestoresMissingFilesWithoutOverwritingCurrentData" in instrumentation,
    "CI builds the last pre-retention release APK for same-signature upgrade verification": "fetch-depth: 0" in workflow and "v0.4.20" in workflow and "most recent published APK baseline" in workflow and "OmniPlayer-previous.apk" in workflow,
    "CI tests legacy migration, in-place upgrade, and uninstall/reinstall using the same probe APK": all(token in uninstall_script for token in ("PREVIOUS_APK", "seed-previous", "verify-upgrade", "verify-reinstall", "adb uninstall \"$APP_ID\"")) and all(token in install_probe for token in ("seed-previous", "verify-upgrade", "verify-reinstall")) and "UserDataInstallProbeTest" in android_runner + uninstall_script + workflow and "appops set" in uninstall_script,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
