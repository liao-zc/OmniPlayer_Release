package com.omniplayer.magnet
import com.omniplayer.core.*
import com.omniplayer.magnet.model.TorrentReadStage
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

class TorrentBlockWaitTimeoutException(val piece: Int, val block: Int) :
    IOException("[BLOCK_WAIT_TIMEOUT] piece $piece block $block")

private data class ReadyTorrentMetadata(
    val handle: TorrentHandle,
    val info: org.libtorrent4j.TorrentInfo
)

/** Read fully written blocks; v2 data also needs a verified Merkle proof. */
class TorrentFileDataSource(
    private val handleProvider: () -> TorrentHandle?,
    private val flushGeneration: () -> Long,
    private val nativeLock: Any,
    private val pieceSignal: java.lang.Object,
    private val startupRangeEnd: () -> Int? = { null },
    private val startupRangeStart: () -> Int? = { null },
    private val onOpenPosition: (Long, Int) -> Unit = { _, _ -> },
    private val onReadPosition: (Long, Int) -> Unit = { _, _ -> },
    private val onReadState: (Long, Int, Int, Boolean, Int, TorrentReadStage) -> Unit = { _, _, _, _, _, _ -> },
    private val onReadTimeout: (Int, Int) -> Unit = { _, _ -> },
    private val isReadRequestCurrent: () -> Boolean = { true },
    private val startupPayloadRate: () -> Int = { 0 },
    /** Torrent file index of the media being read; makes folder moves harmless. */
    private val fileIndex: () -> Int? = { null }
) : BaseDataSource(false) {
    private var file: RandomAccessFile? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    private var torrentOffset = 0L
    private var opened = false
    @Volatile private var closed = false
    private var pieceLength = 0L
    private var lastPrefetched = -1
    private var lastPriorityRefreshAt = 0L
    private var lastAvailabilityRefreshAt = 0L
    private var cachedPieceAvailability = -1
    private var lastReadAheadPieces = emptySet<Int>()
    private var pieceWaitStartedAt = 0L
    private var waitingBlockKey = -1L
    @Volatile private var debugFileOffset = -1L
    @Volatile private var debugPiece = -1
    @Volatile private var debugPieceAvailable = false
    @Volatile private var debugDeadlinePiece = -1
    @Volatile private var debugFlushGeneration = -1L

    private companion object {
        const val SAFE_BLOCK_SIZE = 16 * 1024
        // libtorrent piece deadlines are short-lived scheduling hints. Refresh
        // while the demuxer is blocked so a slow peer cannot leave its requested
        // index piece behind the sequential range for several seconds.
        const val PIECE_PRIORITY_REFRESH_MS = 1_000L
        const val PIECE_AVAILABILITY_REFRESH_MS = 500L
        // Reissue a stalled block request without closing the active decoder source.
        // PeerPool applies its own 15-second reconnect cooldown across readers.
        const val PIECE_WAIT_TIMEOUT_MS = 15_000L
    }

    fun debugInfo() = JSONObject().put("fileOffset", debugFileOffset).put("pieceLength", pieceLength)
        .put("readPiece", debugPiece).put("readPieceAvailable", debugPieceAvailable)
        .put("deadlinePiece", debugDeadlinePiece).put("flushGeneration", debugFlushGeneration)

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val local = File(dataSpec.uri.path ?: throw IOException("文件地址无效"))
        var ready: ReadyTorrentMetadata? = null
        while (ready == null) {
            ready = synchronized(nativeLock) {
                handleProvider()?.let { handle ->
                    if (!handle.isValid) null else {
                        val info = handle.torrentFile()
                        if (TorrentMetadataPolicy.isReadable(handle.isValid, info != null)) {
                            info?.let { ReadyTorrentMetadata(handle, it) }
                        } else null
                    }
                }
            }
            if (ready != null) break
            if (closed || !isReadRequestCurrent() || Thread.currentThread().isInterrupted) {
                throw IOException("torrent metadata wait cancelled")
            }
            try {
                synchronized(pieceSignal) {
                    if (!closed && isReadRequestCurrent()) pieceSignal.wait(250)
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("torrent metadata wait interrupted", e)
            }
        }
        val metadata = ready ?: throw IOException("torrent metadata unavailable")
        val handle = metadata.handle
        val info = metadata.info
        // The file libtorrent actually writes. Resolve it from the torrent when
        // the URI path no longer matches (a move/folder change can leave
        // task.folder stale), otherwise every read would fail as "not in list".
        var localFile = File(dataSpec.uri.path ?: throw IOException("文件地址无效"))
        synchronized(nativeLock) {
            if (!handle.isValid) throw IOException("torrent handle changed during open")
            val files = info.files()
            val byPath = (0 until files.numFiles()).firstOrNull {
                runCatching { File(handle.savePath(), files.filePath(it)).canonicalPath == localFile.canonicalPath }.getOrDefault(false)
            }
            val index = byPath
                ?: fileIndex()?.takeIf { it in 0 until files.numFiles() }
                ?: throw IOException("文件不在当前种子列表中")
            localFile = File(handle.savePath(), files.filePath(index))
            val size = files.fileSize(index)
            if (dataSpec.position > size) throw IOException("播放位置超出文件范围")
            pieceLength = info.pieceLength().toLong()
            if (pieceLength <= 0L) throw IOException("torrent piece length unavailable")
            torrentOffset = files.fileOffset(index)
            debugFileOffset = torrentOffset
            position = dataSpec.position
            remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size - position else minOf(dataSpec.length, size - position)
            uri = dataSpec.uri
            // 在等待文件创建前就把首个需要的分片标为最高优先级，避免起播阶段空等。
            if (position < size) {
                val firstPiece = ((torrentOffset + position) / pieceLength).toInt()
                onOpenPosition(position, firstPiece)
                handle.piecePriority(firstPiece, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(firstPiece, 0)
                val aheadPieces = CachePlaybackPolicy.startupReadAheadPieces(
                    startupRangeStart(), startupRangeEnd(), firstPiece,
                    CachePlaybackPolicy.startupReadAheadCount(pieceLength, startupPayloadRate())
                )
                aheadPieces.forEachIndexed { index, aheadPiece ->
                    if (!handle.havePiece(aheadPiece)) {
                        // Keep a short, rate-sized buffer. The actual demuxer read
                        // still outranks every speculative piece.
                        handle.piecePriority(aheadPiece, Priority.TOP_PRIORITY)
                        handle.setPieceDeadline(aheadPiece, (index + 1) * 500)
                    }
                }
                lastReadAheadPieces = aheadPieces.toSet()
                debugDeadlinePiece = aheadPieces.firstOrNull() ?: -1
            }
        }
        while (!localFile.exists()) {
            if (closed || !isReadRequestCurrent() || Thread.currentThread().isInterrupted) throw IOException("read cancelled or superseded")
            if (handleProvider() == null || Thread.currentThread().isInterrupted) throw IOException("读取已取消")
            try { Thread.sleep(20) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("读取已取消", e) }
        }
        file = RandomAccessFile(localFile, "r").apply { seek(position) }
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
        val blockOffset = pieceOffset % SAFE_BLOCK_SIZE
        val block = pieceOffset / SAFE_BLOCK_SIZE
        val count = minOf(
            length.toLong(), remaining, pieceLength - pieceOffset,
            (SAFE_BLOCK_SIZE - blockOffset).toLong()
        ).toInt()
        val blockKey = (piece.toLong() shl 32) or block.toLong()
        onReadPosition(position, piece)
        if (waitingBlockKey != blockKey) {
            waitingBlockKey = blockKey
            pieceWaitStartedAt = System.currentTimeMillis()
            lastAvailabilityRefreshAt = 0L
        }
        while (true) {
            if (closed || !isReadRequestCurrent() || Thread.currentThread().isInterrupted) throw IOException("read cancelled or superseded")
            val now = System.currentTimeMillis()
            if (now - pieceWaitStartedAt >= PIECE_WAIT_TIMEOUT_MS) {
                runCatching { onReadTimeout(piece, block) }
                // Keep this read open. Throwing here turns a missing piece into a
                // player error, which releases the player and drops its controls.
                pieceWaitStartedAt = System.currentTimeMillis()
                lastAvailabilityRefreshAt = 0L
            }
            val peerAvailability = synchronized(nativeLock) {
                val handle = handleProvider() ?: throw IOException("磁力任务已关闭")
                if (!handle.isValid || Thread.currentThread().isInterrupted) throw IOException("读取已取消")
                handle.torrentFile() ?: throw IOException("元数据不可用")
                val now = System.currentTimeMillis()
                if (lastPrefetched != piece || now - lastPriorityRefreshAt >= PIECE_PRIORITY_REFRESH_MS) {
                    val aheadPieces = CachePlaybackPolicy.startupReadAheadPieces(
                        startupRangeStart(), startupRangeEnd(), piece,
                        CachePlaybackPolicy.startupReadAheadCount(pieceLength, startupPayloadRate())
                    ).toSet()
                    (lastReadAheadPieces - aheadPieces - piece).forEach { stalePiece ->
                        if (!handle.havePiece(stalePiece)) handle.piecePriority(stalePiece, Priority.DEFAULT)
                    }
                    if (lastPrefetched >= 0 && !handle.havePiece(lastPrefetched)) {
                        handle.piecePriority(lastPrefetched, Priority.DEFAULT)
                    }
                    // Prioritize the exact piece requested by the demuxer, including
                    // tail indexes. Keep sequential mode enabled for all other pieces.
                    handle.piecePriority(piece, Priority.TOP_PRIORITY)
                    handle.setPieceDeadline(piece, 0)
                    aheadPieces.forEachIndexed { index, aheadPiece ->
                        if (!handle.havePiece(aheadPiece)) {
                            handle.piecePriority(aheadPiece, Priority.TOP_PRIORITY)
                            handle.setPieceDeadline(aheadPiece, (index + 1) * 500)
                        }
                    }
                    lastReadAheadPieces = aheadPieces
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
                debugPieceAvailable = handle.isBlockReadSafe(piece, block)
                debugFlushGeneration = flushGeneration()
                if (lastAvailabilityRefreshAt == 0L || now - lastAvailabilityRefreshAt >= PIECE_AVAILABILITY_REFRESH_MS) {
                    cachedPieceAvailability = runCatching { handle.pieceAvailability().getOrNull(piece) }.getOrNull() ?: -1
                    lastAvailabilityRefreshAt = now
                }
                cachedPieceAvailability
            }
            val stage = when {
                debugPieceAvailable -> TorrentReadStage.SAFE_TO_READ
                peerAvailability == 0 -> TorrentReadStage.WAITING_FOR_SOURCE
                peerAvailability < 0 -> TorrentReadStage.SOURCE_UNKNOWN
                else -> TorrentReadStage.WAITING_FOR_BLOCK
            }
            onReadState(position, piece, block, debugPieceAvailable, peerAvailability, stage)
            if (debugPieceAvailable) break
            try {
                synchronized(pieceSignal) {
                    if (closed || !isReadRequestCurrent()) throw IOException("read cancelled or superseded")
                    val available = synchronized(nativeLock) {
                        handleProvider()?.takeIf { it.isValid }?.isBlockReadSafe(piece, block) == true
                    }
                    if (!available) pieceSignal.wait(250)
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("读取已取消", interrupted)
            }
        }
        val disk = file ?: throw IOException("视频文件已关闭")
        var read: Int
        var waitingForDisk = false
        while (true) {
            if (closed || !isReadRequestCurrent() || Thread.currentThread().isInterrupted) throw IOException("read cancelled or superseded")
            disk.seek(position)
            read = disk.read(buffer, offset, count)
            if (read >= 0) break
            // Libtorrent can report a completed block just before the storage
            // layer exposes the write through this file handle. Keep the same
            // request alive; turning this short visibility window into an I/O
            // error releases the player and drops its controls.
            debugPieceAvailable = false
            waitingForDisk = true
            onReadState(position, piece, block, false, cachedPieceAvailability, TorrentReadStage.WAITING_FOR_DISK)
            try {
                synchronized(pieceSignal) {
                    if (closed || !isReadRequestCurrent()) throw IOException("read cancelled or superseded")
                    pieceSignal.wait(50)
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("读取已取消", interrupted)
            }
        }
        if (waitingForDisk) onReadState(position, piece, block, true, cachedPieceAvailability, TorrentReadStage.SAFE_TO_READ)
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
            lastPrefetched = -1
            lastReadAheadPieces = emptySet()
            lastPriorityRefreshAt = 0L; lastAvailabilityRefreshAt = 0L
            pieceWaitStartedAt = 0L; waitingBlockKey = -1L; cachedPieceAvailability = -1
            if (opened) { opened = false; transferEnded() }
        }
    }

}