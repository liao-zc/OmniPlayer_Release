"""Guard the search-source migration and verified-piece playback fast path."""
from pathlib import Path

root = Path(__file__).resolve().parents[1]
search = (root / "magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt").read_text(encoding="utf-8")
settings = (root / "magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt").read_text(encoding="utf-8")
source = (root / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentFileDataSource.kt").read_text(encoding="utf-8")
stream = (root / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentHttpStream.kt").read_text(encoding="utf-8")
session = (root / "magnet/src/main/java/com/masterwok/simpletorrentandroid/TorrentSession.kt").read_text(encoding="utf-8")
tasks = (root / "magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt").read_text(encoding="utf-8")

assert 'SearchProvider("clg.im"' not in search
assert 'SearchProvider("clg63.top"' in search
assert 'isRemovedEngine(it.homepage)' in settings
assert 'host == "clg.im"' in settings
assert source.count('Thread.sleep(20)') == 1
assert 'if (debugPieceAvailable) flushed.add(piece)' in source
assert 'val buffer = ByteArray(256 * 1024)' in stream
assert 'AlertType.PIECE_FINISHED -> torrentSession.get()?.onPieceFinished' in session
assert 'listener?.onPieceFinished(' in session
assert 'synchronized(task.pieceAvailabilitySignal) { task.pieceAvailabilitySignal.notifyAll() }' in tasks
assert 'pieceSignal.wait(250)' in source
print("PASS: removed search source and verified-piece read path")
