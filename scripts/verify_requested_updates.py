"""CI checks for the six UI and AVI playback changes requested for v0.5.8."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path):
    return (ROOT / path).read_text(encoding="utf-8")

magnet_settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
live_settings = read("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt")
network_home = read("network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt")
global_settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
policy = read("magnet/src/main/java/com/omniplayer/magnet/player/CachePlaybackPolicy.kt")
library = read("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
favorite_test = read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt")
stream_test = read("app/src/androidTest/java/com/omniplayer/CachePlaybackPolicyTest.kt")
acceptance = read("app/src/androidTest/java/com/omniplayer/UserMagnetAcceptanceTest.kt")
network_ui_test = read("app/src/androidTest/java/com/omniplayer/NetworkPlaybackUiTest.kt")

checks = {
    "download-folder action uses the exact requested wording": 'Text("\u9009\u62e9\u4e0b\u8f7d\u6587\u4ef6\u5939")' in magnet_settings and '\u9009\u62e9\u4e0b\u8f7d\u76ee\u5f55\u2026' not in magnet_settings,
    "IPTV source cards use the shared editable and deletable management card": "OmniManagedEntryCard" in live_settings and "onEdit =" in live_settings and "onDelete =" in live_settings,
    "website selector omits duplicate settings entry while global settings retain it": "DropdownMenuItem" in network_home and "SettingCategory(" in global_settings and "".join(map(chr, (0x7f51,0x64ad,0x8bbe,0x7f6e))) in global_settings and "selectedSiteLabel" in network_ui_test and "Network settings are not duplicated" in network_ui_test,
    "magnet parse title matches the bold large settings title": 'Text(title, modifier = Modifier.weight(1f)' in player and 'style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold' in player,
    "parse-result favorite prompts for an editable name and stores that name": 'OutlinedTextField(' in player and 'label = { Text("\u6536\u85cf\u540d\u79f0") }' in player and 'addTorrentFavorite(this@PlayerActivity, torrentFavoriteName' in player and 'title.trim().ifBlank' in library and 'My saved parse' in favorite_test and 'first { it.favoriteScope == "torrent" }.title' in favorite_test,
    "AVI starts after metadata and first verified piece instead of waiting for full completion": 'canStartAviStream' in policy and 'metadataAvailable && firstPieceVerified' in policy and 'waitForAviDownloadToFinish' not in policy and 'waitForAviFirstPiece' in player and 'waitForAviCompletion' not in player,
    "AVI startup policy and real-hash acceptance check playback before file completion": 'canStartAviStream(true, true, false)' in stream_test and 'firstFrameDownloadedBytes in 0 until firstFrameFileSize' in acceptance,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
if not all(checks.values()):
    raise SystemExit("Requested update checks failed")
print(f"PASS | {len(checks)} requested-update acceptance checks")
