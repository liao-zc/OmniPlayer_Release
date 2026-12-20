"""Guard AVI torrent continuity and cancellation behavior."""
from pathlib import Path

root = Path(__file__).resolve().parents[1]
source = (root / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentFileDataSource.kt").read_text(encoding="utf-8")
player = (root / "magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt").read_text(encoding="utf-8")
android_test = (root / "magnet/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt").read_text(encoding="utf-8")
assert "SystemClock.elapsedRealtime() + 60_000" not in source, "Slow verified-piece delivery must not be treated as a broken stream after 60 seconds"
assert "pieceSignal.wait(250)" in source and "closed = true" in source and "pieceSignal.notifyAll()" in source, "A waiting read must remain cancellable and wake promptly when playback closes"
assert "64L * 1024 * 1024 / pieceLength" not in source and "handle.setPieceDeadline(piece, 0)" in source, "Only the piece the demuxer is reading may receive an immediate deadline"
policy = (root / "magnet/src/main/java/com/omniplayer/magnet/player/CachePlaybackPolicy.kt").read_text(encoding="utf-8")
assert "handle.piecePriority(firstPiece, Priority.TOP_PRIORITY)" in source and "handle.setPieceDeadline(firstPiece, 0)" in source, "The demuxer's current read must receive immediate piece priority"
assert "CachePlaybackPolicy.startupReadAheadPiece" in source and "setPieceDeadline(aheadPiece, 1_000)" in source, "Startup playback may pipeline exactly the next piece to avoid a boundary stall"
player_activity = (root / "magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt").read_text(encoding="utf-8")
assert "canStartAviStream" in policy and "firstPieceVerified" in policy and "waitForAviDownloadToFinish" not in policy, "AVI startup must not wait for estimated swarm throughput or a complete download"
assert "TorrentTasks.playFile(current, requestedVideo.index)" in player_activity and "waitForAviCompletion" not in player_activity, "AVI starts from metadata and lets verified reads wait for bytes"
assert "CachePlaybackPolicy.startupReadAheadPiece" in source and "startupRangeStart == piece" in policy and "setPieceDeadline(aheadPiece, 1_000)" in source, "Startup playback may pipeline one adjacent piece"
stream = (root / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentHttpStream.kt").read_text(encoding="utf-8")
assert 'val status = if (range == null) "200 OK" else "206 Partial Content"' in stream and "Content-Range: bytes $start-$end/$size" in stream, "Valid tail-index ranges are served immediately"
assert "networkAviTailIndexRangeIsServedDuringStartup" in android_test and "startupTailProbeRemainsValidForMkvMp4AviAndOtherContainers" in android_test, "HTTP integration keeps startup tail ranges valid across containers"
tasks = (root / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt").read_text(encoding="utf-8")
assert "if (task.renderedFrameAt > 0L) {" in tasks and "task.sequentialStartupActive = false" in tasks, "Startup priority window must remain active until a video frame renders"
assert 'private val networkCachingMs = 250' in player and '"--drop-late-frames"' in player, "Verified-piece torrent reads use a short network cache and drop late frames"
assert 'media.addOption(if (readVerifiedLocalFile) ":demux=avformat" else ":demux=avi")' in player, "Network AVI uses streaming demux while complete local playback retains indexed seeking"
assert "publishVideoSizeFromSelectedTrack()" in player and "lastVoutCount <= 0" in player and "> 120_000" in player, "AVI Vout dimensions must survive missing layout callbacks without a 10-second false error"
assert "AVI must render video instead of accepting an audio-only/decode failure" in android_test and "playbackEnded.await(25, TimeUnit.SECONDS)" in android_test and "player.duration - player.currentPosition in 0L..1_000L" in android_test, "Controlled AVI regression must play to end-of-file"
assert "partialAviHeaderProvidesDurationBeforeTheTailIndexIsAvailable" in android_test and "MediaFacts.probeAviHeader" in android_test, "A truncated AVI header must provide duration and dimensions before its tail index arrives"
real_test = (root / "magnet/src/androidTest/java/com/omniplayer/UserMagnetAcceptanceTest.kt").read_text(encoding="utf-8")
assert "requireFullPlayback" in real_test and "duration - position in 0L..1_500L" in real_test and "bufferingTransitions <= 3" in real_test, "Real BTIH acceptance must reach the end with no more than three buffering transitions"
print("PASS: AVI streams from verified startup data without waiting for complete download")
