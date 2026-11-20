package com.omniplayer.magnet.model

import com.omniplayer.core.MediaFormats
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
    private var selectedState by mutableStateOf<Set<Int>>(emptySet())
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
    var lastDiscovery = 0L
    @Volatile var lowSupplySince = 0L
    var outgoingUtp by mutableStateOf(false)
    var transportFallbackUsed = false
    var transportRecoveryAt = 0L
    var renderedFrameAt = 0L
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
    @Volatile var waitingFileOffset = -1L
    @Volatile var waitingPiece = -1
    @Volatile var waitingBlock = -1
    @Volatile var waitingBlockSafe = false
    @Volatile var waitingPiecePeers = -1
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
