from pathlib import Path
import re
root = Path(__file__).resolve().parents[1]
def read(path):
    return (root / path).read_text(encoding="utf-8")
app = read("app/build.gradle.kts")
store = read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt")
backup = read("core/src/main/java/com/omniplayer/core/preferences/UserDataBackup.kt")
test = read("app/src/androidTest/java/com/omniplayer/UserDataRetentionTest.kt")
updater = read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
checks = {
    "new application id and current release version": 'applicationId = "com.OmniPlayer"' in app and re.search(r'versionCode = [1-9][0-9]*', app) is not None and re.search(r'versionName = "[0-9]+[.][0-9]+[.][0-9]+"', app) is not None,
    "default media uses Android app-owned external files": 'c.getExternalFilesDir(null) ?: c.filesDir' in store and 'if (download) "Downloads" else "Cache"' in store,
    "default roots use the OmniPlayer package folder": 'defaultBtFoldersAreInsideOmniPlayerAppDataFolder' in test and '/Android/data/com.OmniPlayer/files' in test,
    "recovery snapshots remain under app-owned files": 'context.getExternalFilesDir(null) ?: context.filesDir' in backup and 'Recovery/shared_prefs' in backup,
    "old package restore prompt stays removed": 'retention-access-prompt-dismissed' not in main,
    "update cleanup cannot delete user media": 'apk.delete()' in updater and 'deleteRecursively' not in updater and 'SettingsStore.root' not in updater,
    "debug and release use the stable signing configuration": 'buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("fmp")' in app and 'buildTypes.getByName("release").signingConfig = signingConfigs.getByName("fmp")' in app,
}
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + "\t" + name)
if not all(checks.values()):
    raise SystemExit("User data retention checks failed")
