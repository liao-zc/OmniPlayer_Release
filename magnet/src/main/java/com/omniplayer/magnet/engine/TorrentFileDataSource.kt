package com.omniplayer.magnet
import com.omniplayer.core.*
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.Priority
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Read only verified torrent pieces, including after seeking into an uncached region. */
class TorrentFileDataSource(private val handleProvider: () -> TorrentHandle?, private val flushGeneration: () -> Long, private val nativeLock: Any, private val pieceSignal: java.lang.Object) : BaseDataSource(false) {
    private var file: RandomAccessFile? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    private var torrentOffset = 0L
    private var torrentEnd = 0L
    private var opened = false
    private var pieceLength = 0L
    private var lastPrefetched = -1
    private val flushed = mutableSetOf<Int>()
    @Volatile private var debugFileOffset = -1L
    @Volatile private var debugPiece = -1
    @Volatile private var debugPieceAvailable = false
    @Volatile private var debugDeadlinePiece = -1
    @Volatile private var debugFlushGeneration = -1L

    fun debugInfo() = JSONObject().put("fileOffset", debugFileOffset).put("pieceLength", pieceLength)
        .put("readPiece", debugPiece).put("readPieceAvailable", debugPieceAvailable)
        .put("deadlinePiece", debugDeadlinePiece).put("flushGeneration", debugFlushGeneration)

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val local = File(dataSpec.uri.path ?: throw IOException("文件地址无效"))
        synchronized(nativeLock) {
        val handle = handleProvider() ?: throw IOException("磁力任务已关闭")
        val info = handle.torrentFile() ?: throw IOException("尚未取得文件元数据")
        val files = info.files()
        val index = (0 until files.numFiles()).firstOrNull {
            File(handle.savePath(), files.filePath(it)).canonicalPath == local.canonicalPath
        } ?: throw IOException("文件不在当前种子列表中")
        val size = files.fileSize(index)
        if (dataSpec.position > size) throw IOException("播放位置超出文件范围")
        pieceLength = info.pieceLength().toLong()
        torrentOffset = files.fileOffset(index)
        debugFileOffset = torrentOffset
        torrentEnd = torrentOffset + size
        position = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size - position else minOf(dataSpec.length, size - position)
        uri = dataSpec.uri
        // 在等待文件创建前就把首个需要的分片标为最高优先级，避免起播阶段空等。
        if (position < size) {
            val firstPiece = ((torrentOffset + position) / pieceLength).toInt()
            handle.piecePriority(firstPiece, Priority.TOP_PRIORITY)
            handle.setPieceDeadline(firstPiece, 0)
        }
        }
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (!local.exists()) {
            if (handleProvider() == null || Thread.currentThread().isInterrupted) throw IOException("读取已取消")
            if (SystemClock.elapsedRealtime() >= deadline) throw IOException("尚无可播放分片，资源节点未提供数据")
            try { Thread.sleep(20) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("读取已取消", e) }
        }
        file = RandomAccessFile(local, "r").apply { seek(position) }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val absolute = torrentOffset + position
        val piece = (absolute / pieceLength).toInt()
        val pieceOffset = (absolute % pieceLength).toInt()
        debugPiece = piece
        val count = minOf(length.toLong(), remaining, pieceLength - pieceOffset).toInt()
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (piece !in flushed) {
            synchronized(nativeLock) {
                val handle = handleProvider() ?: throw IOException("磁力任务已关闭")
                if (!handle.isValid || Thread.currentThread().isInterrupted) throw IOException("读取已取消")
                handle.torrentFile() ?: throw IOException("元数据不可用")
                if (lastPrefetched != piece) {
                    if (lastPrefetched >= 0 && !handle.havePiece(lastPrefetched)) {
                        handle.piecePriority(lastPrefetched, Priority.DEFAULT)
                    }
                    handle.piecePriority(piece, Priority.TOP_PRIORITY)
                    handle.setPieceDeadline(piece, 0)
                    debugDeadlinePiece = piece
                    // Bound urgent read-ahead by bytes so large 4K/remux pieces do
                    // not flood the picker with a 128-256 MiB deadline window.
                    // Keep at least one piece ahead; the current read piece stays
                    // highest priority and later deadlines remain cancellable.
                    val ahead = (64L * 1024 * 1024 / pieceLength).coerceIn(1L, 16L).toInt()
                    val end = minOf(piece + ahead, ((torrentEnd - 1) / pieceLength).toInt())
                    for (next in piece + 1..end) if (!handle.havePiece(next)) {
                        handle.setPieceDeadline(next, 1_000 * (next - piece))
                    }
                    lastPrefetched = piece
                }
                debugPieceAvailable = handle.havePiece(piece)
                debugFlushGeneration = flushGeneration()
                // libtorrent 2.x removed the 1.x disk cache. havePiece() is only
                // true after the verified piece has been written, so the bytes are
                // already readable; waiting for CACHE_FLUSHED only adds latency.
                if (debugPieceAvailable) flushed.add(piece)
            }
            if (piece in flushed) break
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw IOException("piece 尚未校验；piece=$piece，文件偏移=$absolute")
            }
            try {
                synchronized(pieceSignal) {
                    val available = synchronized(nativeLock) { handleProvider()?.takeIf { it.isValid }?.havePiece(piece) == true }
                    if (!available) pieceSignal.wait(50)
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("读取已取消", interrupted)
            }
        }
        val disk = file ?: throw IOException("视频文件已关闭")
        disk.seek(position)
        val read = disk.read(buffer, offset, count)
        if (read < 0) throw IOException("已校验分片尚未写入文件")
        position += read
        remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try { file?.close() } finally {
            file = null
            uri = null
            flushed.clear(); lastPrefetched = -1
            if (opened) { opened = false; transferEnded() }
        }
    }
}
