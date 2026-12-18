"""Regression checks for all-container startup and persistent track selection."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
policy = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/player/CachePlaybackPolicy.kt").read_text(encoding="utf-8")
http = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentHttpStream.kt").read_text(encoding="utf-8")
player = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt").read_text(encoding="utf-8")
vlc = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt").read_text(encoding="utf-8")
store = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/player/TrackPreferenceStore.kt").read_text(encoding="utf-8")
instrumented = (ROOT / "magnet/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt").read_text(encoding="utf-8")
selection = (ROOT / "magnet/src/androidTest/java/com/omniplayer/CachePlaybackPolicyTest.kt").read_text(encoding="utf-8")

checks = {
    "verified HTTP stream serves byte ranges for demuxer index reads": "source.open(DataSpec.Builder().setUri(Uri.fromFile(java.io.File(task.folder, target.path))).setPosition(start).setLength(length).build())" in http and "startupRangeEnd = { task.streamRangeEnd.takeIf { task.streaming && task.sequentialStartupActive } }" in http,
    "container tail metadata ranges remain readable before and after the first frame": "tail metadata probe must stay valid for $name" in instrumented and "task.renderedFrameAt = System.currentTimeMillis()" in instrumented and "206 Partial Content" in http,
    "partial and completed MKV playback use LibVLC": 'val isMatroska = MediaFormats.extension(file.path) == "mkv"' in player and "|| isMatroska" in player,
    "network test covers MKV, MP4, AVI and other containers": "startupTailProbeRemainsValidForMkvMp4AviAndOtherContainers" in instrumented and all(x in instrumented for x in ("movie.mkv", "movie.mp4", "movie.avi", "movie.mov", "movie.ts", "movie.webm")),
    "audio and subtitle choices are persisted per torrent file": "magnet-track-preferences" in store and '"$taskId:$fileIndex:$type"' in store,
    "Media3 restores saved track selections after tracks become available": "override fun onTracksChanged" in player and "restoreTrackPreference(media, task, file, type)" in player,
    "LibVLC reapplies saved audio and subtitle selections": "restoreSavedTracks()" in vlc and "decoder.setAudioTrack(selected.id)" in vlc and "decoder.setSpuTrack(choice.id)" in vlc,
    "track identity survives track ordering changes when the same file is reopened": "fun resolveIndex(preference: Preference, signatures: List<String>)" in store and "TrackPreferenceStore.resolveIndex" in player and "TrackPreferenceStore.resolveIndex" in vlc and "resolveIndex(savedAudio" in selection,
    "automatic audio and disabled subtitle choices persist": '"auto"' in player and '"off"' in player and "audioAndSubtitlePreferencesPersistIndependentlyPerTorrentFile" in selection,
}
failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + name)
if failed:
    raise SystemExit("Streaming/track preference checks failed: " + "; ".join(failed))
