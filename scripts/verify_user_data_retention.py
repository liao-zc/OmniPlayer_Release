from pathlib import Path
root=Path(__file__).resolve().parents[1]
def read(p): return (root/p).read_text(encoding='utf-8')
app=read('app/build.gradle.kts')
store=read('core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt')
backup=read('core/src/main/java/com/omniplayer/core/preferences/UserDataBackup.kt')
test=read('app/src/androidTest/java/com/omniplayer/UserDataRetentionTest.kt')
updater=read('core/src/main/java/com/omniplayer/core/update/AppUpdater.kt')
main=read('app/src/main/java/com/omniplayer/MainActivity.kt')
checks={
 'new application id is com.OmniPlayer and version advanced': 'applicationId = "com.OmniPlayer"' in app and 'versionCode = 82' in app and 'versionName = "0.4.41"' in app,
 'default downloads and playback data use Android app-owned external files': 'c.getExternalFilesDir(null) ?: c.filesDir' in store and 'if (download) "Downloads" else "Cache"' in store,
 'default roots are tested under Android/data/com.OmniPlayer/files': 'defaultBtFoldersAreInsideOmniPlayerAppDataFolder' in test and '/Android/data/com.OmniPlayer/files' in test,
 'recovery snapshots are stored inside the same app-owned files directory': 'context.getExternalFilesDir(null) ?: context.filesDir' in backup and 'Recovery/shared_prefs' in backup,
 'old package restore prompt is removed': 'retention-access-prompt-dismissed' not in main and '淇濈暀鐢ㄦ埛鏁版嵁' not in main,
 'update cleanup cannot delete download/cache data': 'apk.delete()' in updater and 'deleteRecursively' not in updater and 'SettingsStore.root' not in updater,
 'debug and release signing configurations remain shared': 'buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("fmp")' in app and 'buildTypes.getByName("release").signingConfig = signingConfigs.getByName("fmp")' in app,
}
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL')+'\t'+name)
failed=[name for name,ok in checks.items() if not ok]
if failed: raise SystemExit('Failed checks: '+'; '.join(failed))
