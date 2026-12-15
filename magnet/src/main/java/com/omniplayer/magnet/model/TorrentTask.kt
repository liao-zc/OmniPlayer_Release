package com.omniplayer.magnet.model

import com.omniplayer.core.MediaFormats
import com.omniplayer.core.media.DownloadRateEstimate
import com.omniplayer.magnet.engine.TorrentFileRateTracker
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.masterwok.simpletorrentandroid.TorrentSession
import kotlinx.coroutines.Job
import org.libtorrent4j.TorrentHandle
import java.io.File
import java.security.MessageDigest

data class TaskFile(val index: Int, val path: String, val size: Long, val done: Long = 0) {
    val video get() = MediaFormats.isVideo(path)
}

data class TorrentReadState(
    val fileOffset: Long,
    val piece: Int,
    val block: Int,
    val safeReadable: Boolean,
    /** Number of currently connected peers whose bitfields advertise this piece; -1 means unknown. */
    val peersWithPiece: Int,
    val stage: TorrentReadStage = TorrentReadStage.WAITING_FOR_SOURCE,
    val updatedAtMs: Long,
    val noSourceSinceMs: Long
)

enum class TorrentReadStage { WAITING_FOR_SOURCE, SOURCE_UNKNOWN, WAITING_FOR_BLOCK, WAITING_FOR_DISK, SAFE_TO_READ }

data class TorrentReadPosition(val fileOffset: Long, val piece: Int, val atMs: Long)

object TorrentReadAvailabilityPolicy {
    const val REDISCOVERY_DELAY_MS = 5_000L
    const val MAX_STATE_AGE_MS = 2_500L

    fun shouldRediscover(state: TorrentReadState?, nowMs: Long): Boolean =
        state != null && !state.safeReadable && state.peersWithPiece == 0 &&
            state.noSourceSinceMs > 0L && nowMs >= state.updatedAtMs &&
            nowMs - state.updatedAtMs <= MAX_STATE_AGE_MS && nowMs - state.noSourceSinceMs >= REDISCOVERY_DELAY_MS

    fun rediscoveryDelayMs(previousAttempts: Int): Long = when (previousAttempts.coerceAtLeast(0)) {
        0 -> 0L
        1 -> 15_000L
        2 -> 30_000L
        else -> 60_000L
    }

    fun shouldRetryRediscovery(attempts: Int, lastAttemptAtMs: Long, nowMs: Long): Boolean =
        lastAttemptAtMs <= 0L || nowMs < lastAttemptAtMs ||
            nowMs - lastAttemptAtMs >= rediscoveryDelayMs(attempts)
}

/** Reject stale/corrupt task rows that can otherwise reappear as phantom downloads after restart. */
object PersistedTaskPolicy {
    fun validIdentity(id: String, source: String): Boolean {
        if (!id.matches(Regex("(?i)(?:[a-f0-9]{40}|[a-f0-9]{64})"))) return false
        if (!source.startsWith("magnet:?", true) && !source.startsWith("http://", true) && !source.startsWith("https://", true)) return false
        val hash = Regex("(?i)(?:^|[?&])xt=urn:btih:([a-f0-9]{40})(?:&|$)").find(source)?.groupValues?.get(1)
        return if (hash != null) id.equals(hash, true) else id.equals(
            MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }, true
        )
    }
}

class TorrentTask(val id: String, var source: String, val title: String, folder: File, download: Boolean) {
    var folder by mutableStateOf(folder)
    var download by mutableStateOf(download)
    var files by mutableStateOf<List<TaskFile>>(emptyList())
    private val fileRateTracker = TorrentFileRateTracker()
    var fileRates by mutableStateOf<Map<Int, DownloadRateEstimate>>(emptyMap())
    private var selectedState by mutableStateOf<Set<Int>>(emptySet())
    var pendingFileSelection by mutableStateOf<Set<Int>?>(null)
    private val selectionChanges = java.util.ArrayDeque<String>()
    var selected: Set<Int>
        get() = selectedState
        set(value) {
            synchronized(selectionChanges) {
                if (value != selectedState) {
                    if (selectionChanges.size >= 20) selectionChanges.removeFirst()
                    val caller = Throwable().stackTrace.drop(1).take(4).joinToString(" <- ") { "${it.className}.${it.methodName}:${it.lineNumber}" }
                    selectionChanges.addLast("${System.currentTimeMillis()} $selectedState -> $value @ $caller")
                }
                selectedState = value
            }
        }
    fun recentSelectionChanges(): List<String> = synchronized(selectionChanges) { selectionChanges.toList() }
    var deletedFiles by mutableStateOf<Set<Int>>(emptySet())
    var deletingFiles by mutableStateOf<Set<Int>>(emptySet())
    var playingIndex by mutableIntStateOf(-1)
    var status by mutableStateOf("等待任务调度…")
    var unplayableReason by mutableStateOf("")
    var paused by mutableStateOf(false)
    var cancelled by mutableStateOf(false)
    var complete by mutableStateOf(false)
    // True only after libtorrent itself hashed every wanted piece to completion.
    // Restoring must never infer completion from on-disk file length, because
    // libtorrent pre-allocates full-length sparse files for partial downloads.
    @Volatile var verifiedComplete = false
    @Volatile var completionPaused = false
    var queued by mutableStateOf(true)
    var done by mutableLongStateOf(0)
    var total by mutableLongStateOf(0)
    var peers by mutableIntStateOf(0)
    var rate by mutableIntStateOf(0)
    var payloadRate by mutableIntStateOf(0)
    var payloadBytes by mutableLongStateOf(0)
    var dhtNodes by mutableLongStateOf(0)
    var seeds by mutableIntStateOf(0)
    var connectionCount by mutableIntStateOf(0)
    var networkMessage by mutableStateOf("")
    var downloadLimit by mutableIntStateOf(0)
    var uploadLimit by mutableIntStateOf(0)
    val startedAt = System.currentTimeMillis()
    var downloadCreatedAt = 0L
    var metadataAt = 0L
    var peerAt = 0L
    var verifiedPieceAt = 0L
    var playbackAt = 0L
    var rebufferCount = 0
    val discoveryStage get() = when {
        paused -> "PAUSED"
        queued -> "QUEUED"
        complete -> "COMPLETED"
        files.isEmpty() -> "METADATA"
        peers == 0 && connectionCount > 0 -> "HANDSHAKE"
        peers == 0 -> "DISCOVERY"
        done == 0L -> "WAITING_VERIFIED_PIECE"
        payloadRate < 1024 -> "LOW_SUPPLY"
        else -> "TRANSFERRING"
    }

    fun updateFileRates(elapsedMs: Long, progressFiles: List<TaskFile>) {
        fileRates = fileRateTracker.update(elapsedMs, progressFiles)
    }

    fun rateForFile(index: Int?): DownloadRateEstimate? {
        if (index != null) return fileRates[index]
        val rates = files
            .filter { it.index in selected || (streaming && it.index == playingIndex) }
            .mapNotNull { fileRates[it.index] }
            .takeIf { it.isNotEmpty() } ?: return null
        return DownloadRateEstimate(
            bytesPerSecond = rates.sumOf { it.bytesPerSecond },
            lastProgressAtElapsedMs = rates.filter { it.bytesPerSecond > 0L }
                .maxOfOrNull { it.lastProgressAtElapsedMs } ?: 0L
        )
    }

    var lastDiscovery = 0L
    @Volatile var lowSupplySince = 0L
    var outgoingUtp by mutableStateOf(false)
    var transportFallbackUsed = false
    var transportRecoveryAt = 0L
    /** 有节点但长时间收不到有效数据时，是否已经做过一次强制加密重连。 */
    var encryptionBoostUsed = false
    var renderedFrameAt = 0L
    /** Last time the tail container index (moov/cues/AVI index) was re-promoted. */
    @Volatile var tailIndexUrgeAt = 0L
    /**
     * Where the container index lives, probed from the file head.
     * -3 = not probed yet, -1 = index at head (faststart), -2 = non-ISO container,
     * >= 0 = byte offset within the file where a trailing ISO BMFF `moov` starts.
     */
    @Volatile var indexTailStart = -3L
    /** Byte offset within the file where a head-resident index (faststart moov) ends, or -1. */
    @Volatile var indexHeadEnd = -1L
    /** Last time the file head was probed for the index location. */
    @Volatile var indexProbeAt = 0L
    var lastPayloadAt = System.currentTimeMillis()
    var retainedCache by mutableStateOf(false)
    val nativeLock = Any()
    val pieceAvailabilitySignal: java.lang.Object = Object()
    var selectionPaused = false
    var streaming = false
    @Volatile var playbackFromLocalFile = false
    @Volatile var streamRangeStart = -1
    @Volatile var streamRangeEnd = -1
    @Volatile var sequentialStartupActive = false
    @Volatile var tailRefillPending = false
    @Volatile var lastSeekPositionMs = -1L
    @Volatile var lastSeekPiece = -1
    var viewers = 0
    var playbackFailed = false
    var readState by mutableStateOf<TorrentReadState?>(null)
        private set
    private val readTraceLock = Any()
    private var lastTracedPiece = -1
    var readTrace by mutableStateOf<List<TorrentReadPosition>>(emptyList())
        private set
    private val readRecoveryLock = Any()
    private var recoveryPiece = -1
    private var recoveryBlock = -1
    private var recoveryAttempts = 0
    private var lastRediscoveryAtMs = 0L
    val waitingFileOffset get() = readState?.fileOffset ?: -1L
    val waitingPiece get() = readState?.piece ?: -1
    val waitingBlock get() = readState?.block ?: -1
    val waitingBlockSafe get() = readState?.safeReadable == true
    val waitingPiecePeers get() = readState?.peersWithPiece ?: -1
    fun updateReadState(fileOffset: Long, piece: Int, block: Int, safe: Boolean, peersWithPiece: Int, stage: TorrentReadStage) {
        val now = System.currentTimeMillis()
        if (safe) synchronized(readRecoveryLock) {
            recoveryPiece = -1
            recoveryBlock = -1
            recoveryAttempts = 0
            lastRediscoveryAtMs = 0L
        }
        val previous = readState
        val noSourceSince = if (!safe && peersWithPiece == 0) {
            previous?.takeIf {
                it.piece == piece && it.block == block && it.noSourceSinceMs > 0L &&
                    now >= it.updatedAtMs && now - it.updatedAtMs <= TorrentReadAvailabilityPolicy.MAX_STATE_AGE_MS
            }
                ?.noSourceSinceMs ?: now
        } else 0L
        readState = TorrentReadState(fileOffset, piece, block, safe, peersWithPiece, stage, now, noSourceSince)
    }
    fun recordReadPosition(fileOffset: Long, piece: Int) = synchronized(readTraceLock) {
        if (piece == lastTracedPiece) return@synchronized
        lastTracedPiece = piece
        readTrace = (readTrace + TorrentReadPosition(fileOffset, piece, System.currentTimeMillis())).takeLast(12)
    }
    fun shouldRediscoverReadSource(piece: Int, block: Int, nowMs: Long): Boolean = synchronized(readRecoveryLock) {
        if (piece != recoveryPiece || block != recoveryBlock) {
            recoveryPiece = piece
            recoveryBlock = block
            recoveryAttempts = 0
            lastRediscoveryAtMs = 0L
        }
        if (!TorrentReadAvailabilityPolicy.shouldRetryRediscovery(recoveryAttempts, lastRediscoveryAtMs, nowMs)) return@synchronized false
        recoveryAttempts++
        lastRediscoveryAtMs = nowMs
        true
    }
    fun clearReadState() {
        readState = null
        synchronized(readTraceLock) { lastTracedPiece = -1; readTrace = emptyList() }
        synchronized(readRecoveryLock) { recoveryPiece = -1; recoveryBlock = -1; recoveryAttempts = 0; lastRediscoveryAtMs = 0L }
    }
    @Volatile var readWaitTimeoutAt = 0L
    @Volatile var readWaitTimeoutPiece = -1
    @Volatile var readWaitTimeoutBlock = -1
    @Volatile var handle: TorrentHandle? = null
    @Volatile var engine: TorrentSession? = null
    var job: Job? = null
    var lastUsed = System.currentTimeMillis()
    var stopping = false
    var deleteQueued = false
    var clearing by mutableStateOf(false)
    var destination: File? = null
    var moving = false
}
