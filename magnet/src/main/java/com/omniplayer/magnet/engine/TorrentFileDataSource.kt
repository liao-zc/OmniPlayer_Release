package com.omniplayer.magnet
import com.omniplayer.core.*
import android.net.Uri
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
class TorrentFileDataSource(private val handleProvider: () -> TorrentHandle?, private val flushGeneration: () -> Long, private val nativeLock: Any, private val pieceSignal: java.lang.Object, private val startupRangeEnd: () -> Int? = { null }, private val startupRangeStart: () -> Int? = { null }) : BaseDataSource(false) {
    private var file: RandomAccessFile? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    private var torrentOffset = 0L
    private var fileName = ""
    private var opened = false
    @Volatile private var closed = false
    private var pieceLength = 0L
    private var lastPrefetched = -1
    private var lastPriorityRefreshAt = 0L
    private var pieceWaitStartedAt = 0L
    private val flushed = mutableSetOf<Int>()
    @Volatile private var debugFileOffset = -1L
    @Volatile private var debugPiece = -1
    @Volatile private var debugPieceAvailable = false
    @Volatile private var debugDeadlinePiece = -1
    @Volatile private var debugFlushGeneration = -1L

    private companion object {
        const val PIECE_PRIORITY_REFRESH_MS = 5_000L
        const val PIECE_WAIT_TIMEOUT_MS = 10 * 60_000L
    }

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
        position = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size - position else minOf(dataSpec.length, size - position)
        uri = dataSpec.uri
        fileName = local.name
        // 在等待文件创建前就把首个需要的分片标为最高优先级，避免起播阶段空等。
        if (position < size) {
            val firstPiece = ((torrentOffset + position) / pieceLength).toInt()
            handle.piecePriority(firstPiece, Priority.TOP_PRIORITY)
            handle.setPieceDeadline(firstPiece, 0)
            val aheadPiece = CachePlaybackPolicy.aviStartupReadAheadPiece(
                local.name, startupRangeStart(), startupRangeEnd(), firstPiece
            )
            if (aheadPiece != null && !handle.havePiece(aheadPiece)) {
                // An AVI can start near the end of its first torrent piece. Fetch
                // exactly the next piece in parallel so demuxing does not stall
                // immediately after consuming a tiny tail of the first piece.
                handle.setPieceDeadline(aheadPiece, 10_000)
                debugDeadlinePiece = aheadPiece
            }
        }
        }
        while (!local.exists()) {
            if (closed || Thread.currentThread().isInterrupted) throw IOException("read cancelled")
            if (handleProvider() == null || Thread.currentThread().isInterrupted) throw IOException("读取已取消")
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
        if (piece != lastPrefetched) pieceWaitStartedAt = System.currentTimeMillis()
        while (piece !in flushed) {
            if (closed || Thread.currentThread().isInterrupted) throw IOException("read cancelled")
            if (System.currentTimeMillis() - pieceWaitStartedAt >= PIECE_WAIT_TIMEOUT_MS) {
                throw IOException("等待已校验分片超时（分片 $piece），可跳转到时间轴标记的缓存区间或重试")
            }
            synchronized(nativeLock) {
                val handle = handleProvider() ?: throw IOException("磁力任务已关闭")
                if (!handle.isValid || Thread.currentThread().isInterrupted) throw IOException("读取已取消")
                handle.torrentFile() ?: throw IOException("元数据不可用")
                val now = System.currentTimeMillis()
                if (lastPrefetched != piece || now - lastPriorityRefreshAt >= PIECE_PRIORITY_REFRESH_MS) {
                    if (lastPrefetched >= 0 && !handle.havePiece(lastPrefetched)) {
                        handle.piecePriority(lastPrefetched, Priority.DEFAULT)
                    }
                    val startupStart = startupRangeStart()
                    // AVI demuxers probe their tail index before decoding frame 1.
                    // Keep those speculative reads from overriding sequential startup.
                    if (CachePlaybackPolicy.prioritizeReadPiece(fileName, startupStart, startupStart == null, piece)) {
                        handle.piecePriority(piece, Priority.TOP_PRIORITY)
                        handle.setPieceDeadline(piece, 0)
                    } else if (CachePlaybackPolicy.isStartupTailRead(fileName, startupStart, startupRangeEnd(), piece)) {
                        // Preserve immediate head priority while fetching AVI's end index
                        // in parallel with the sequential startup data.
                        handle.setPieceDeadline(piece, 10_000)
                    }
                    debugDeadlinePiece = piece
                    // AVI/OpenDML parsers seek across the file while opening.
                    // Speculative deadlines for many large BT pieces expire
                    // together on slow swarms and scatter the picker away from
                    // the playback range. TorrentTasks already sets a
                    // sequential range for read-ahead; keep only this exact
                    // currently requested piece urgent.
                    lastPrefetched = piece
                    lastPriorityRefreshAt = now
                }
                debugPieceAvailable = handle.havePiece(piece)
                debugFlushGeneration = flushGeneration()
                // libtorrent 2.x removed the 1.x disk cache. havePiece() is only
                // true after the verified piece has been written, so the bytes are
                // already readable; waiting for CACHE_FLUSHED only adds latency.
                if (debugPieceAvailable) flushed.add(piece)
            }
            if (piece in flushed) break
            try {
                synchronized(pieceSignal) {
                    if (closed) throw IOException("read cancelled")
                    val available = synchronized(nativeLock) { handleProvider()?.takeIf { it.isValid }?.havePiece(piece) == true }
                    if (!available) pieceSignal.wait(250)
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
        closed = true
        synchronized(pieceSignal) { pieceSignal.notifyAll() }
        try { file?.close() } finally {
            file = null
            uri = null
            flushed.clear(); lastPrefetched = -1
            lastPriorityRefreshAt = 0L; pieceWaitStartedAt = 0L
            if (opened) { opened = false; transferEnded() }
        }
    }
}
