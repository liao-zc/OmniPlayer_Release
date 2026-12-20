"""Acceptance checks for the current IPTV settings and first-entry refresh changes."""
from pathlib import Path
import json

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

settings = read("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt")
activity = read("live/src/main/java/com/omniplayer/live/channels/IptvActivity.kt")
repository = read("live/src/main/java/com/omniplayer/live/source/IptvPlaylistRepository.kt")
store = read("live/src/main/java/com/omniplayer/live/source/IptvStore.kt")
global_settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
test = read("live/src/androidTest/java/com/omniplayer/IptvPlaylistParserTest.kt")
policy_test = read("live/src/test/java/com/omniplayer/live/IptvM3uParserTest.kt")

checks = {
    "live settings title follows the back button at the left edge": 'Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically)' in settings and 'Text("直播设置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)' in settings and "Arrangement.SpaceBetween" not in settings,
    "source cards use the shared entry-card component": "OmniManagedEntryCard" in settings and "onEdit =" in settings and "onDelete =" in settings,
    "add and select M3U use shared operation buttons; source edits save once": 'Text("\u6dfb\u52a0\u76f4\u64ad\u6e90")' in settings and 'Text("\u4fdd\u5b58")' in settings and settings.count("OmniActionButton(") >= 2 and "modifier.height(48.dp)" in read("core/src/main/java/com/omniplayer/core/ui/OmniActions.kt"),
    "selected M3U file is parsed immediately and its original path is shown as the source address": 'IptvPlaylistRepository.fetch(picked.absolutePath)' in settings and 'IptvStore.parseM3u(body, picked.name)' in settings and 'copy(url = picked.absolutePath)' in settings and "playlist-${System.currentTimeMillis()}" not in settings,
    "playlist repository reads a direct local path and validates readable files": 'url.startsWith("file:", true) || !url.contains("://")' in repository and 'file.isFile && file.canRead()' in repository,
    "direct local playlist paths are retained by source persistence": '(!url.contains("://") && java.io.File(url).isFile)' in store,
    "a live page refreshes on entry only when its cached playlist has no valid channel": 'if (target != null && IptvStore.needsInitialPlaylistRefresh(cached, target.optimizeChannelList)) loadPlaylist(target)' in activity and 'IptvStore.needsInitialPlaylistRefresh(cached, fallback.optimizeChannelList)' in activity and 'fun needsInitialPlaylistRefresh(' in store and 'cachedPlaylistRequiresRefreshOnlyWhenNoValidHttpChannelExists' in policy_test,
    "new installations default automatic update checks to enabled": 'SettingsCatalog.defaultBoolean(this@SettingsActivity, "autoUpdateCheck", true)' in global_settings and 'getBoolean("auto-update-check", true)' in main and json.loads(read("app/src/main/assets/settings/catalog.json")).get("globalDefaults", {}).get("autoUpdateCheck") is True,
    "a saved automatic update choice overrides the default": 'prefs.edit().putBoolean("auto-update-check", it).apply()' in global_settings,
    "unit test covers parsing from the original selected-file path": 'localPlaylistRepositoryReadsSelectedUtf8File' in policy_test and 'IptvPlaylistRepository.fetch(file.absolutePath)' in policy_test,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
failed = [name for name, passed in checks.items() if not passed]
report = ROOT / "manual-shots" / "current-iptv-settings-verification.json"
report.parent.mkdir(parents=True, exist_ok=True)
report.write_text(json.dumps([{"check": name, "passed": passed} for name, passed in checks.items()], ensure_ascii=False, indent=2), encoding="utf-8")
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
print(f"PASS | {len(checks)} IPTV settings acceptance checks")
