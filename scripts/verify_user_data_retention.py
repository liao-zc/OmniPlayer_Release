from pathlib import Path

root = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (root / path).read_text(encoding="utf-8")

manifest = read("app/src/main/AndroidManifest.xml")
app_gradle = read("app/build.gradle.kts")
store = read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt")
backup = read("core/src/main/java/com/omniplayer/core/preferences/UserDataBackup.kt")
application = read("app/src/main/java/com/omniplayer/OmniPlayerApplication.kt")
tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
updater = read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
instrumentation = read("app/src/androidTest/java/com/omniplayer/UserDataRetentionTest.kt")
uninstall_script = read("scripts/verify_uninstall_reinstall.sh")
android_runner = read("scripts/run_android_regressions.sh")
legacy_rules = read("app/src/main/res/xml/backup_rules.xml")
modern_rules = read("app/src/main/res/xml/data_extraction_rules.xml")

checks = {
    "stable package id and release signing remain configured": 'applicationId = "com.freemangnetplayer"' in app_gradle and 'buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("fmp")' in app_gradle and 'buildTypes.getByName("release").signingConfig = signingConfigs.getByName("fmp")' in app_gradle,
    "Android auto backup retains preferences and imported config on reinstall": 'android:allowBackup="true"' in manifest and 'android:fullBackupContent="@xml/backup_rules"' in manifest and 'android:dataExtractionRules="@xml/data_extraction_rules"' in manifest and 'domain="sharedpref" path="."' in legacy_rules and modern_rules.count('domain="sharedpref" path="."') == 2 and 'path="iptv-sources/"' in legacy_rules and modern_rules.count('path="iptv-sources/"') == 2,
    "torrent media roots use uninstall-persistent Android media storage": "externalMediaDirs.firstOrNull()" in store and 'if (download) "Downloads" else "Cache"' in store and "OmniPlayer" in store and "relocateDirectory(legacy, durable)" in store and 'putString("$key-legacy",' in store,
    "existing persisted task paths rebase after media migration": "durableTaskPath(c, row.getString(\"folder\"))" in tasks and '?.let { SettingsStore.durableTaskPath(c, it) }' in tasks and "putString(key, durable.absolutePath)" in store,
    "preferences and imported files restore before feature initialization and snapshot on app exit": 'android:name=".OmniPlayerApplication"' in manifest and "SettingsStore.root(this, download = true)" in application and "UserDataBackup.restoreIfNeeded(this)" in application and "UserDataBackup.snapshot(this)" in application and "UserDataBackup.snapshot(context)" in updater and 'File(sourceRoot, "custom-font.ttf")' in backup and 'File(sourceRoot, "iptv-sources")' in backup,
    "updater cleanup is limited to stale installer APK files": "apk.delete()" in updater and "deleteRecursively" not in updater and "SettingsStore.root" not in updater,
    "CI instrumentation covers folder migration and preference restore": "defaultBtFoldersAreOutsideAppPrivateExternalFiles" in instrumentation and "cacheAndDownloadFoldersMoveWithoutLosingTheirContents" in instrumentation and "preferenceSnapshotRestoresMissingFilesWithoutOverwritingCurrentData" in instrumentation,
    "CI performs a real uninstall and reinstall round trip": "adb uninstall \"$APP_ID\"" in uninstall_script and "retentionPhase seed" in uninstall_script and "retentionPhase verify" in uninstall_script and "verify_uninstall_reinstall.sh" in android_runner and "uninstall_reinstall_retention" in android_runner,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
