from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
updater = read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
receiver = read("core/src/main/java/com/omniplayer/core/update/UpdateReceivers.kt")

checks = {
    "magnet settings opens the magnet-only section": 'putExtra("section", "magnet")' in main,
    "global settings remains reachable from home": 'putExtra("section", "menu")' in main,
    "home tab survives activity recreation": "var selectedTab by rememberSaveable" in main,
    "home cards use a landscape row": 'if (landscape) Row(Modifier.weight(1f).fillMaxWidth()' in main,
    "player controls are not reset visible on every AndroidView update": "if (player != null && !floating) overlay.visibility = View.VISIBLE" not in player,
    "released stale view does not clear the active overlay": "if (activeOverlay === releasedOverlay) activeOverlay = null" in player,
    "media metadata is cached by source during UI refresh": "private fun mediaFactsFor(source: String, task: TorrentTask, file: TaskFile)" in player and "MediaFacts.save(this,link" not in player,
    "update invokes the Android package installer": "Intent(Intent.ACTION_INSTALL_PACKAGE)" in updater and "FLAG_GRANT_READ_URI_PERMISSION" in updater,
    "package replacement removes matching APK and relaunches": 'installedVersion.removePrefix("v") == apkVersion.removePrefix("v")' in receiver and "context.startActivity(launch)" in receiver,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)

failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
