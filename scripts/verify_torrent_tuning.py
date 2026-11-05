"""Guard safe torrent lane, retry, and per-swarm session-state configuration."""
from pathlib import Path

root = Path(__file__).resolve().parents[1]
tasks = (root / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt").read_text(encoding="utf-8")
live = (root / "live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt").read_text(encoding="utf-8")
assert "if (download) SettingsStore.maxDownloads(context) else SettingsStore.maxCaches(context)" in tasks
assert "values.size - SettingsStore.maxCaches(context)" in tasks
assert "noPeer || stalled || lowSupply -> 6_000" in tasks
assert '"torrent-session-state-${task.id}.bin"' in tasks
assert 'legacySessionState.copyTo(sessionStateFile, overwrite = false)' in tasks
assert 'File(context.filesDir, "torrent-session-state-${task.id}.bin.tmp")' in tasks
assert "runCatching { it.delete() }" in tasks
schedule = tasks.split("fun schedule()", 1)[1].split("private fun connectExplicitPeers", 1)[0]
assert "var stateChanged = false" in schedule and "if (stateChanged) persist()" in schedule
assert "FilledTonalButton(onClick = { entries = (entries + IptvSource" in live
assert live.count(".height(44.dp)") >= 2
assert live.count("containerColor = Color(0xFFDCEFEB), contentColor = iptvTeal") >= 2
print("PASS: independent task limits, faster low-supply discovery, isolated session state, and compact light live-source buttons")
