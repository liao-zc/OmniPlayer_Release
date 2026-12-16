"""Guard safe torrent lane, retry, and per-swarm session-state configuration."""
from pathlib import Path

root = Path(__file__).resolve().parents[1]
tasks = (root / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt").read_text(encoding="utf-8")
live = (root / "live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt").read_text(encoding="utf-8")
assert "if (download) SettingsStore.maxDownloads(context) else SettingsStore.maxCaches(context)" in tasks
assert "values.size - SettingsStore.maxCaches(context)" in tasks
assert "if (noPeer || stalled || lowSupply || missingReadPiece)" in tasks
assert "waitingInBackground = task.download && task.viewers == 0 && noPeer" in tasks
assert "waitingInBackground -> 60_000" in tasks
assert "val discoveryInterval = if (waitingInBackground) 60_000L else 15_000L" in tasks
assert '"torrent-session-state-${task.id}.bin"' in tasks
assert 'legacySessionState.copyTo(sessionStateFile, overwrite = false)' in tasks
assert 'File(context.filesDir, "torrent-session-state-${task.id}.bin.tmp")' in tasks
assert "runCatching { it.delete() }" in tasks
schedule = tasks.split("fun schedule()", 1)[1].split("private fun connectExplicitPeers", 1)[0]
assert "var stateChanged = false" in schedule and "if (stateChanged) persist()" in schedule
actions = (root / "core/src/main/java/com/omniplayer/core/ui/OmniActions.kt").read_text(encoding="utf-8")
assert "OmniManagedEntryCard(" in live and "添加直播源" in live and "Text(\"保存\")" in live
assert live.count("OmniActionButton(") >= 2
assert "modifier = modifier.height(48.dp)" in actions and "RoundedCornerShape(12.dp)" in actions
print("PASS: independent task limits, faster low-supply discovery, isolated session state, and shared live-source action buttons")
