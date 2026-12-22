package com.omniplayer.magnet

import com.omniplayer.magnet.protocol.ed2k.Ed2kFileDataSource
import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import com.omniplayer.magnet.protocol.ed2k.Ed2kTransferEngine
import com.omniplayer.magnet.player.MagnetPlayerMessagePolicy
import com.omniplayer.magnet.engine.TorrentFileManagementPolicy
import com.omniplayer.magnet.model.*
import com.omniplayer.core.*
import com.omniplayer.core.media.FullscreenPlaybackPolicy
import com.omniplayer.core.media.PlaybackCommands
import com.omniplayer.core.media.PlaybackControlsPolicy
import com.omniplayer.core.media.PlayerControlsLayoutPolicy
import com.omniplayer.core.media.PlayerControlButton
import com.omniplayer.core.media.PlayerControlsOverlay
import com.omniplayer.core.ui.OmniPageHeader
import com.omniplayer.core.media.PlayerGestureLayer
import com.omniplayer.core.media.DownloadTaskEstimate
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.Manifest
import android.net.Uri
import android.widget.TextView
import android.view.View
import android.view.WindowManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.*
import androidx.media3.datasource.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.lifecycle.lifecycleScope
import org.libtorrent4j.TorrentHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val FILE_LIST_DEFAULT_VISIBLE_ITEMS = 10
private val FILE_LIST_ROW_MIN_HEIGHT = 50.dp
private val FILE_LIST_MAX_HEIGHT = (FILE_LIST_ROW_MIN_HEIGHT.value * FILE_LIST_DEFAULT_VISIBLE_ITEMS).dp
private data class PlayerEd2kResult(
    val name: String,
    val size: Long,
    val sources: Int,
    val completeSources: Int,
    val link: String
)
private data class NetworkPeerDiagnostic(val address: String, val client: String, val downloadRate: Int, val uploadRate: Int)
private data class NetworkDiagnosticSnapshot(
    val currentTracker: String,
    val trackers: List<Pair<String, Boolean>>,
    val webSeeds: List<String>,
    val peers: List<NetworkPeerDiagnostic>,
    val error: String,
    val downloadRate: Int,
    val uploadRate: Int,
    val connectionLimit: Int
)

class PlayerActivity : ComponentActivity() {
    private var player by mutableStateOf<Player?>(null)
    private var appPlaybackVolume = 1f
    // Keep the last LibVLC snapshot when playback reports an error and the
    // player is released. This is included in the opt-in real-magnet CI dump.
    private var lastVlcDebug = JSONObject()
    private var fullscreen by mutableStateOf(false)
    private var floating by mutableStateOf(false)
    private var pipRequested = false
    private var normalOrientation = android.content.res.Configuration.ORIENTATION_PORTRAIT
    private var speed by mutableFloatStateOf(1f)
    private var requested by mutableStateOf(false)
    private var autoPlay = true
    private var playerMessage by mutableStateOf("")
    private var savedPosition = 0L
    private var effectivePlaybackMs = 0L
    private var lastPlaybackSampleAt = 0L
    private var lastPlaybackSamplePosition = -1L
    private var autoCacheRetained = false
    // Monotonic per-media duration shown in the UI. It only grows, so a player
    // or demuxer that transiently reports 0 cannot make the timeline vanish.
    private var stableDurationMs = 0L
    private var stableDurationKey = ""
    private var retryAfter = 0L
    private var lastStartupUrgeAt = 0L
    private var startupUrgeJob: Job? = null
    private var pendingAudioProbeKey: String? = null
    private var pendingAudioProbeJob: Job? = null
    private var playbackStartGeneration = 0L
    private var task by mutableStateOf<TorrentTask?>(null)
    private var controlsVisible by mutableStateOf(true)
    private var controlsHide: Runnable? = null
    private var lastEmbeddedControl = "none"
    private val feedbackHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var attached = false
    private var pendingTorrentReadRetry: Runnable? = null
    private var superseded = false
    private var lastHistoryAt=0L
    private var qualityHeight = 0
    private var durationCacheKey = ""
    private var cachedMediaFacts = 0L to 0
    private var cachedHistoryDuration = 0L
    private val verifiedLocalRetryAttempts = mutableSetOf<String>()
    private var aviHeaderProbeKey = ""
    private var mkvHeaderProbeAt = 0L
    private var mkvHeaderProbeKey = ""
    private var mkvHeaderProbeJob: Job? = null
    companion object { private var activePlayer = java.lang.ref.WeakReference<PlayerActivity>(null) }
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activePlayer.get()?.takeIf { it !== this && !it.isFinishing && !it.isDestroyed }?.let { previous ->
            previous.superseded = true; previous.requested = false
            previous.releasePlayer()
            previous.task?.let { if (previous.attached) { it.viewers = (it.viewers - 1).coerceAtLeast(0); previous.attached = false } }
            previous.finish()
        }
        activePlayer = java.lang.ref.WeakReference(this)
        window.setBackgroundDrawableResource(android.R.color.black)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        val source = intent.getStringExtra("source") ?: intent.data?.toString().orEmpty()
        val title = intent.getStringExtra("title").orEmpty().ifBlank { "资源解析" }
        val result = runCatching { TorrentTasks.obtain(this, source, title, intent.getStringExtra("mode") == "download") }
        task = result.getOrNull()
        effectivePlaybackMs = savedInstanceState?.getLong("effective-playback-ms", 0L) ?: 0L
        autoCacheRetained = task?.retainedCache == true
        task?.let { TorrentTasks.releaseOtherTemporaryTasks(it) }
        requested = savedInstanceState?.getBoolean("play-requested") ?: (intent.getStringExtra("mode") == "play")
        // A completed retained file is already playable locally. Resuming its
        // torrent here can temporarily clear the restored completion state;
        // the first UI tick would then open a network stream and keep it for the
        // whole session instead of switching to the verified local copy.
        val hasVerifiedLocalVideo = task?.let { restored ->
            restored.files.any { file ->
                file.video && file.index !in restored.deletedFiles &&
                    StoredVideos.verifiedLocalFile(restored, file) != null
            }
        } == true
        if (requested) task?.let { if ((it.paused || it.cancelled) && !hasVerifiedLocalVideo) TorrentTasks.resume(it) }
        autoPlay = savedInstanceState?.getBoolean("autoplay") ?: true
        val requestedFileIndex = task?.playingIndex ?: Regex("(?i)(?:[?&])so=(\\d+)(?:&|$)").find(source)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        savedPosition = savedInstanceState?.getLong("position") ?: task?.let {
            CachePlaybackPolicy.resumePosition(
                LibraryStore.playbackPosition(this, it.id, requestedFileIndex),
                LibraryStore.playbackDuration(this, it.id, requestedFileIndex)
            )
        } ?: 0L
        speed = savedInstanceState?.getFloat("speed") ?: 1f
        fullscreen = savedInstanceState?.getBoolean("fullscreen") ?: false
        updateSystemBars()
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79), background = Color(0xFFF3F8FA)), harmonizeBrandColors = false) {
                val current = task
                val checkedPlaybackFileIndex = current?.let { torrent ->
                    TorrentFileManagementPolicy.checkedPlaybackFileIndex(
                        playingIndex = torrent.playingIndex,
                        pendingSelection = torrent.pendingFileSelection,
                        selectedFiles = torrent.selected,
                        playableVideoFiles = torrent.files
                            .asSequence()
                            .filter { it.video && it.index !in torrent.deletedFiles }
                            .map { it.index }
                            .toSet()
                    )
                }
                val configuration = LocalConfiguration.current
                val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                val inlineVideoHeight = if (landscape) {
                    minOf(configuration.screenHeightDp * 0.58f, configuration.screenWidthDp * 9f / 16f).coerceAtLeast(160f).dp
                } else (configuration.screenWidthDp * 9f / 16f).coerceAtLeast(180f).dp
                var playbackUiTick by remember(current) { mutableIntStateOf(0) }
                var fallbackPromptRaised by remember(current) { mutableStateOf(false) }
                var fallbackConfirmationVisible by remember(current) { mutableStateOf(false) }
                var showEd2kSearchPanel by remember(current) { mutableStateOf(false) }
                var ed2kSearchState by remember(current) { mutableStateOf("未开始") }
                var ed2kSearchResults by remember(current) { mutableStateOf(emptyList<PlayerEd2kResult>()) }
                LaunchedEffect(current, showEd2kSearchPanel) {
                    if (!showEd2kSearchPanel) return@LaunchedEffect
                    ed2kSearchState = "正在连接电驴网络"
                    val query = current?.let { it.ed2kFallbackQuery.ifBlank { it.title } }.orEmpty()
                    runCatching { withContext(Dispatchers.IO) { Ed2kTransferEngine.startSearch(query) } }
                        .onFailure { ed2kSearchState = it.localizedMessage.orEmpty() }
                    while (showEd2kSearchPanel) {
                        runCatching {
                            withContext(Dispatchers.IO) { Ed2kTransferEngine.searchResults() }
                        }.onSuccess { json ->
                            val snapshot = JSONObject(json)
                            val rows = snapshot.optJSONArray("results")
                            ed2kSearchResults = buildList {
                                for (index in 0 until (rows?.length() ?: 0)) {
                                    val row = rows?.optJSONObject(index) ?: continue
                                    val link = row.optString("link")
                                    if (link.startsWith("ed2k://", true)) add(PlayerEd2kResult(
                                        row.optString("name"), row.optLong("size"), row.optInt("sources"),
                                        row.optInt("completeSources"), link
                                    ))
                                }
                            }
                            ed2kSearchState = when {
                                snapshot.optString("error").isNotBlank() -> snapshot.optString("error")
                                snapshot.optString("state") == "RUNNING" -> "正在查询电驴服务端和 Kad，可先选择已返回结果"
                                ed2kSearchResults.isEmpty() -> "搜索完成，没有找到可用文件"
                                else -> "找到 ${ed2kSearchResults.size} 个资源"
                            }
                        }.onFailure { ed2kSearchState = it.localizedMessage.orEmpty() }
                        delay(1_000L)
                    }
                }
                LaunchedEffect(current) {
                    while (true) {
                        if (!fallbackPromptRaised && current?.ed2kFallbackQuery?.isNotBlank() == true) {
                            fallbackPromptRaised = true
                            fallbackConfirmationVisible = true
                        }
                        playbackUiTick++
                        val active = player
                        val file = current?.files?.firstOrNull { it.index == current.playingIndex }
                        val nowElapsed = android.os.SystemClock.elapsedRealtime()
                        val currentPosition = active?.currentPosition ?: -1L
                        if (current != null && active?.isPlaying == true && current.renderedFrameAt > 0L &&
                            currentPosition >= 0L && lastPlaybackSamplePosition >= 0L && currentPosition > lastPlaybackSamplePosition
                        ) {
                            effectivePlaybackMs += (nowElapsed - lastPlaybackSampleAt).coerceIn(0L, 1_000L)
                            if (!autoCacheRetained && AutoCachePolicy.shouldRetain(effectivePlaybackMs)) {
                                autoCacheRetained = TorrentTasks.retainAutoCache(current)
                            }
                            lastPlaybackSampleAt = nowElapsed
                            lastPlaybackSamplePosition = currentPosition
                        } else if (active?.isPlaying == true && (current?.renderedFrameAt ?: 0L) > 0L && currentPosition >= 0L) {
                            lastPlaybackSampleAt = nowElapsed
                            lastPlaybackSamplePosition = currentPosition
                        } else {
                            lastPlaybackSampleAt = 0L
                            lastPlaybackSamplePosition = -1L
                        }
                        if (current != null && file != null && active?.isPlaying == true &&
                            System.currentTimeMillis() - lastHistoryAt > 5000) {
                            lastHistoryAt = System.currentTimeMillis()
                            LibraryStore.addPlayback(
                                this@PlayerActivity, file.path.substringAfterLast('/'),
                                StoredVideos.fileSource(current, file), active.currentPosition, active.duration.coerceAtLeast(0L)
                            )
                        }
                        delay(500)
                    }
                }
                val activeFile = remember(current, playbackUiTick) { current?.files?.firstOrNull { it.index == current.playingIndex } }
                val activeFileName = activeFile?.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: title
                var favoriteSources by remember { mutableStateOf(LibraryStore.readFavorites(this).map { it.source }.toSet()) }
                var torrentFavorite by remember(current) { mutableStateOf(current?.let { LibraryStore.isTorrentFavorite(this, it.source) } == true) }
                var showTorrentFavoriteDialog by remember { mutableStateOf(false) }
                var torrentFavoriteName by remember(current) { mutableStateOf(current?.title.orEmpty()) }
                var fileDialog by remember { mutableStateOf(false) }
                var videoOnly by remember { mutableStateOf(false) }
                var qualityDialog by remember { mutableStateOf(false) }
                var deleteDialog by remember { mutableStateOf(false) }
                var networkDiagnosticsVisible by remember(current) { mutableStateOf(false) }
                var networkDiagnosticSnapshot by remember(current) { mutableStateOf(NetworkDiagnosticSnapshot("", emptyList(), emptyList(), emptyList(), "", 0, 0, 0)) }
                var deleteFileIndex by remember { mutableIntStateOf(-1) }
                var inlineVideoPosition by remember(current) { mutableStateOf(IntOffset.Zero) }
                var inlineVideoSize by remember(current) { mutableStateOf(IntSize.Zero) }
                BackHandler(enabled = fullscreen && !floating) { changeFullscreen(false) }
                LaunchedEffect(current, networkDiagnosticsVisible) {
                    if (!networkDiagnosticsVisible || current == null) return@LaunchedEffect
                    while (networkDiagnosticsVisible) {
                        networkDiagnosticSnapshot = runCatching {
                            val handle = current.handle?.takeIf { it.isValid }
                            val status = handle?.status()
                            NetworkDiagnosticSnapshot(
                                currentTracker = status?.currentTracker().orEmpty(),
                                trackers = handle?.trackers()?.map { it.url() to it.isVerified() }.orEmpty(),
                                webSeeds = handle?.urlSeeds().orEmpty(),
                                peers = handle?.peerInfo()?.take(30)?.map {
                                    NetworkPeerDiagnostic(it.ip(), it.client(), it.downSpeed(), it.upSpeed())
                                }.orEmpty(),
                                error = status?.errorCode()?.takeIf { it.isError() }?.getMessage().orEmpty(),
                                downloadRate = status?.downloadPayloadRate() ?: 0,
                                uploadRate = status?.uploadPayloadRate() ?: 0,
                                connectionLimit = status?.connectionsLimit() ?: 0
                            )
                        }.getOrElse {
                            networkDiagnosticSnapshot.copy(error = it.localizedMessage.orEmpty())
                        }
                        delay(1_000L)
                    }
                }
                if (current != null) {
                        LaunchedEffect(current) {
                            while (true) {
                                val requestedVideo = current.files.firstOrNull { candidate ->
                                    candidate.video && candidate.index == current.playingIndex && candidate.index !in current.deletedFiles
                                }
                                val completeLocalFile = requestedVideo?.takeIf { candidate ->
                                    StoredVideos.verifiedLocalFile(current, candidate) != null
                                } ?: if (requestedVideo == null) {
                                    current.files.firstOrNull { candidate ->
                                        candidate.video && candidate.index in current.selected && candidate.index !in current.deletedFiles &&
                                            StoredVideos.verifiedLocalFile(current, candidate) != null
                                    } ?: current.files.firstOrNull { candidate ->
                                        candidate.video && candidate.index !in current.deletedFiles &&
                                            StoredVideos.verifiedLocalFile(current, candidate) != null
                                    }
                                } else null
                                if (attached && current.streaming && current.renderedFrameAt == 0L && requestedVideo != null &&
                                    MediaFormats.extension(requestedVideo.path) == "avi") {
                                    val firstPieceVerified = synchronized(current.nativeLock) {
                                        current.handle?.takeIf { it.isValid }?.let { handle ->
                                            current.streamRangeStart >= 0 && handle.havePiece(current.streamRangeStart)
                                        } == true
                                    }
                                    val partialFile = listOfNotNull(current.folder, current.destination)
                                        .asSequence().map { File(it, requestedVideo.path) }.firstOrNull { it.isFile && it.length() > 4096L }
                                    val probeKey = "${current.id}:${requestedVideo.index}"
                                    if (firstPieceVerified && partialFile != null && aviHeaderProbeKey != probeKey) {
                                        aviHeaderProbeKey = probeKey
                                        lifecycleScope.launch(Dispatchers.IO) {
                                            val facts = MediaFacts.probeAviHeader(partialFile)
                                            if (facts.first > 0L || facts.second > 0) {
                                                MediaFacts.save(this@PlayerActivity, StoredVideos.fileSource(current, requestedVideo), facts.first, facts.second)
                                                withContext(Dispatchers.Main) { if (!isFinishing && task === current) durationCacheKey = "" }
                                            } else withContext(Dispatchers.Main) { if (aviHeaderProbeKey == probeKey) aviHeaderProbeKey = "" }
                                        }
                                    }
                                }
                                if (attached && current.streaming && current.renderedFrameAt == 0L && requestedVideo != null &&
                                    MediaFormats.extension(requestedVideo.path) == "mkv" && player?.duration?.let { it > 0L } != true) {
                                    val probeKey = "${current.id}:${requestedVideo.index}"
                                    val now = System.currentTimeMillis()
                                    if (mkvHeaderProbeJob?.isActive != true &&
                                        (mkvHeaderProbeKey != probeKey || now - mkvHeaderProbeAt >= 5_000L)) {
                                        mkvHeaderProbeKey = probeKey
                                        mkvHeaderProbeAt = now
                                        mkvHeaderProbeJob = lifecycleScope.launch(Dispatchers.IO) {
                                            val duration = readVerifiedMatroskaDuration(current, requestedVideo)
                                            if (duration > 0L) {
                                                val source = StoredVideos.fileSource(current, requestedVideo)
                                                MediaFacts.save(this@PlayerActivity, source, duration, 0)
                                                withContext(Dispatchers.Main) {
                                                    if (!isFinishing && task === current && current.playingIndex == requestedVideo.index) {
                                                        durationCacheKey = ""
                                                        (player as? VlcTorrentPlayer)?.updateDurationHint(duration)
                                                    }
                                                }
                                            }
                                            withContext(Dispatchers.Main) {
                                                if (mkvHeaderProbeKey == probeKey) mkvHeaderProbeJob = null
                                            }
                                        }
                                    }
                                }
                                // A queued move target does not change where the verified
                                // pieces currently live, so it must not block streaming;
                                // only an in-flight moveStorage does.
                                val torrentReadyForStream = !current.cancelled && !current.paused && !current.queued && !current.moving
                                val isAvi = requestedVideo?.path?.substringAfterLast('.', "")?.lowercase() in setOf("avi", "divx")
                                val firstStreamPieceVerified = isAvi && synchronized(current.nativeLock) {
                                    current.handle?.takeIf { it.isValid }?.let { handle ->
                                        current.streamRangeStart >= 0 && handle.havePiece(current.streamRangeStart)
                                    } == true
                                }
                                if (attached && requested && requestedVideo != null && !current.streaming && completeLocalFile == null) {
                                    // Start the stream when metadata is ready; the data source waits for verified pieces.
                                    TorrentTasks.playFile(current, requestedVideo.index)
                                }
                                // 移动中的任务无法从稳定的本地路径读取，这里给出明确
                                // 原因，避免界面一直停在“等待首个可读分片”。
                                if (attached && requested && player == null && current.moving) {
                                    playerMessage = "正在迁移已下载分片，完成后自动开始播放"
                                }
                                // 起播阶段周期性催促文件头与尾部索引分片：播放器在
                                // 解析 moov/cues/AVI index 时会阻塞读取，只依赖顺序
                                // 下载游标会让这些分片排在整个文件之后。
                                if (attached && current.streaming && current.renderedFrameAt == 0L &&
                                    (player != null || requested) && System.currentTimeMillis() - lastStartupUrgeAt > 5_000) {
                                    lastStartupUrgeAt = System.currentTimeMillis()
                                    if (startupUrgeJob?.isActive != true) {
                                        startupUrgeJob = lifecycleScope.launch(Dispatchers.IO) {
                                            TorrentTasks.urgeStartup(current)
                                        }
                                    }
                                }
                                val bufferingPlayer = player
                                if (bufferingPlayer != null && bufferingPlayer.playWhenReady &&
                                    bufferingPlayer.playbackState == Player.STATE_BUFFERING) {
                                    playerMessage = waitingPlaybackMessage(current, requestedVideo, current.renderedFrameAt > 0L)
                                }
                                val activePlayer = player
                                if (attached && requested && activePlayer != null && requestedVideo != null &&
                                    CachePlaybackPolicy.handoffCompletedStream(
                                        isStreaming = current.streaming,
                                        isPlayingRequested = activePlayer.playWhenReady,
                                        isAlreadyLocal = current.playbackFromLocalFile,
                                        completeLocalCopyExists = completeLocalFile?.index == requestedVideo.index
                                    )) {
                                    // Keep playback alive through the final AVI index/tail reads. Once every
                                    // piece is verified on disk, stop depending on the HTTP/BT range server.
                                    preserveSelectedAudioTrack(activePlayer, current, requestedVideo)
                                    savedPosition = activePlayer.currentPosition.coerceAtLeast(0L)
                                    autoPlay = activePlayer.playWhenReady
                                    TorrentTasks.playLocalFile(current, requestedVideo.index)
                                    releasePlayer()
                                    runCatching { startPlayback(current, requestedVideo) }.onFailure {
                                        releasePlayer()
                                        playerMessage = "本地完整文件切换失败：${it.localizedMessage}"
                                        retryAfter = System.currentTimeMillis() + 3000
                                    }
                                }
                                if (attached && requested && player == null && (completeLocalFile != null || torrentReadyForStream) && current.files.isNotEmpty() && System.currentTimeMillis() > retryAfter) {
                                    val file = completeLocalFile ?: current.files.firstOrNull { it.index == current.playingIndex && it.video && it.index !in current.deletedFiles }
                                        ?: current.files.filter { it.video && it.index !in current.deletedFiles }.sortedWith(compareByDescending<TaskFile> { it.index in current.selected }.thenByDescending { it.done >= it.size }.thenByDescending { it.size }).firstOrNull()
                                    if (file != null) {
                                        if (savedPosition <= 0L) savedPosition = CachePlaybackPolicy.resumePosition(
                                            LibraryStore.playbackPosition(this@PlayerActivity, current.id, file.index),
                                            LibraryStore.playbackDuration(this@PlayerActivity, current.id, file.index)
                                        )
                                        if (completeLocalFile == null) TorrentTasks.playFile(current, file.index) else TorrentTasks.playLocalFile(current, file.index)
                                        runCatching { startPlayback(current, file) }.onFailure { releasePlayer(); playerMessage = "播放器准备失败：${it.localizedMessage}"; retryAfter = System.currentTimeMillis() + 3000 }
                                    } else playerMessage = "该链接没有可识别的视频文件，可选择文件下载"
                                }
                                if (attached && applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) { runCatching {
                                    val peerRows = JSONArray()
                                    runCatching {
                                        synchronized(current.nativeLock) { current.handle?.takeIf { it.isValid }?.peerInfo()?.take(16)?.forEach { peer ->
                                            peerRows.put(JSONObject().put("address", peer.ip()).put("client", peer.client())
                                                .put("progressPpm", peer.progressPpm()).put("downloaded", peer.totalDownload())
                                                .put("rate", peer.downSpeed()).put("flags", peer.flags()).put("source", peer.source().toInt()))
                                        } }
                                    }
                                    val rows = JSONArray()
                                    current.files.forEach { rows.put(JSONObject().put("index", it.index).put("path", it.path).put("size", it.size).put("done", it.done).put("selected", it.index in current.selected)) }
                                    val currentVideo = current.files.firstOrNull { it.index == current.playingIndex }
                                    val localPath = currentVideo?.let { StoredVideos.verifiedLocalFile(current, it) }
                                    val localCandidates = JSONArray().apply {
                                        listOfNotNull(current.folder, current.destination).distinctBy { it.absolutePath }.forEach { root ->
                                            currentVideo?.let { video -> File(root, video.path).let { file ->
                                                put(JSONObject().put("path", file.absolutePath).put("exists", file.isFile).put("length", file.takeIf { it.isFile }?.length() ?: 0L))
                                            } }
                                        }
                                    }
                                    val startupPieces = JSONArray()
                                    val readTrace = JSONArray().also { trace -> current.readTrace.forEach { point ->
                                        trace.put(JSONObject().put("fileOffset", point.fileOffset).put("piece", point.piece).put("atMs", point.atMs))
                                    } }
                                    synchronized(current.nativeLock) {
                                        current.handle?.takeIf { it.isValid }?.let { handle ->
                                            runCatching {
                                                val pieces = handle.status(TorrentHandle.QUERY_PIECES).pieces()
                                                val first = current.streamRangeStart.coerceAtLeast(0)
                                                val inspect = (first..minOf(first + 7, current.streamRangeEnd)).toMutableSet()
                                                if (current.streamRangeEnd >= first) {
                                                    inspect.add(maxOf(first, current.streamRangeEnd - 1))
                                                    inspect.add(current.streamRangeEnd)
                                                }
                                                for (piece in inspect) {
                                                    startupPieces.put(JSONObject().put("index", piece).put("verified", piece < pieces.size() && pieces.getBit(piece)))
                                                }
                                            }
                                        }
                                    }
                                    File(filesDir, "torrent-check.json").writeText(JSONObject().put("source", current.source).put("id", current.id)
                                        .put("metadata", current.files.isNotEmpty()).put("complete", current.complete).put("peers", current.peers).put("downloaded", current.done).put("total", current.total)
                                        .put("stage", current.discoveryStage).put("metadataMilliseconds", if (current.metadataAt > 0) current.metadataAt - current.startedAt else -1)
                                        .put("peerMilliseconds", if (current.peerAt > 0) current.peerAt - current.startedAt else -1)
                                        .put("verifiedPieceMilliseconds", if (current.verifiedPieceAt > 0) current.verifiedPieceAt - current.startedAt else -1)
                                        .put("playbackMilliseconds", if (current.playbackAt > 0) current.playbackAt - current.startedAt else -1).put("rebufferCount", current.rebufferCount)
                                        .put("peerEvents", JSONArray(current.engine?.recentPeerEvents() ?: emptyList<String>())).put("selectionEvents", JSONArray(current.recentSelectionChanges())).put("activityInstance", System.identityHashCode(this@PlayerActivity)).put("diskBackend", "POSIX").put("peerDetails", peerRows).put("files", rows).put("localPlaybackPath", localPath?.absolutePath.orEmpty()).put("localPlaybackCandidates", localCandidates).put("decoder", if (player is VlcTorrentPlayer) "LibVLC" else "Media3").put("playing", player?.isPlaying == true).put("position", player?.currentPosition ?: 0)
                                        .put("renderedFrameAt", current.renderedFrameAt).put("playRequested", requested).put("playWhenReady", player?.playWhenReady == true).put("duration", player?.duration?.takeIf { it > 0L } ?: currentVideo?.let { MediaFacts.read(this@PlayerActivity, StoredVideos.fileSource(current, it)).first } ?: 0L).put("buffered", player?.bufferedPosition ?: 0).put("playerError", playerMessage).put("retainedCache", current.retainedCache).put("speed", speed).put("status", current.status).put("folder", current.folder.absolutePath).put("paused", current.paused)
                                        .put("aviFirstPieceVerified", firstStreamPieceVerified)
                                        .put("payloadRate", current.payloadRate).put("payloadBytes", current.payloadBytes)
                                        .put("rate", current.rate).put("dhtNodes", current.dhtNodes).put("seeds", current.seeds)
                                        .put("downloadLimit", current.downloadLimit).put("uploadLimit", current.uploadLimit)
                                        .put("outgoingUtp", current.outgoingUtp).put("fullscreen", fullscreen).put("floating", floating).put("transportFallbackUsed", current.transportFallbackUsed).put("metadataReplacements", current.engine?.metadataReplacements ?: 0).put("restoredTrackers", current.engine?.restoredTrackers ?: 0).put("networkMessage", current.networkMessage)
                                        .put("streaming", current.streaming).put("playbackFromLocalFile", current.playbackFromLocalFile).put("sequentialStartupActive", current.sequentialStartupActive).put("streamRangeStart", current.streamRangeStart).put("streamRangeEnd", current.streamRangeEnd).put("lastSeekPositionMs", current.lastSeekPositionMs).put("lastSeekPiece", current.lastSeekPiece).put("startupPieces", startupPieces).put("readTrace", readTrace).put("readState", current.readState?.let { state -> JSONObject().put("fileOffset", state.fileOffset).put("piece", state.piece).put("block", state.block).put("safeReadable", state.safeReadable).put("peersWithPiece", state.peersWithPiece).put("stage", state.stage.name) }).put("cacheFlushGeneration", current.engine?.cacheFlushGeneration ?: -1L)
                                        .put("controllerEnabled", controlsVisible).put("controllerFullyVisible", controlsVisible).put("controllerRootVisibility", if (controlsVisible) View.VISIBLE else View.GONE).put("qualityViewVisibility", -1).put("lastEmbeddedControl", lastEmbeddedControl).put("playerClass", player?.javaClass?.simpleName.orEmpty()).put("playerDebug", (player as? VlcTorrentPlayer)?.debugInfo() ?: lastVlcDebug)
                                        .put("videoHeight", player?.videoSize?.height ?: 0).put("qualityHeight", qualityHeight).put("ed2kBootstrap", Ed2kTransferEngine.bootstrapStatus()).put("ed2kNetwork", Ed2kTransferEngine.networkStatus()).put("storedQueue", JSONArray().also { a -> StoredVideos.queue(current).forEach { row -> a.put(JSONObject().put("task", row.first.id).put("index", row.second.index).put("done", row.second.done).put("size", row.second.size)) } }).put("queued", current.queued).put("cancelled", current.cancelled).put("currentFile", current.playingIndex).toString())
                                    val tasks = JSONArray()
                                    TorrentTasks.tasks.values.forEach { tasks.put(JSONObject().put("id", it.id).put("done", it.done).put("total", it.total).put("paused", it.paused).put("queued", it.queued).put("cancelled", it.cancelled).put("folder", it.folder.absolutePath)) }
                                    File(filesDir, "tasks-check.json").writeText(tasks.toString())
                                }.onFailure { android.util.Log.w("OmniPlayer", "Unable to update debug state", it) } }
                                delay(500)
                            }
                        }
                }
                Box(Modifier.fillMaxSize()) {
                if (fullscreen || floating) {
                    Box(Modifier.fillMaxSize().background(Color.Black))
                } else {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.omniplayer.core.ui.OmniPageHeader(
                        title = activeFileName,
                        onBack = { finish() },
                        actions = {
                            IconButton(onClick = { startActivity(Intent().setClassName(packageName, "com.omniplayer.settings.SettingsActivity").putExtra("section", "magnet")) }) {
                                Icon(Icons.Default.Settings, "设置", tint = Color.Black)
                            }
                        }
                    )
                    val compact = LocalConfiguration.current.screenHeightDp < 720
                    val bodyScroll = rememberScrollState()
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(bodyScroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current == null) {
                        Text("任务启动失败：${result.exceptionOrNull()?.localizedMessage}")
                    } else {
                        val resumeMagnetSearch = {
                            showEd2kSearchPanel = false
                            runCatching { Ed2kTransferEngine.stopSearch() }
                            TorrentTasks.resume(current)
                        }
                        val playbackSurfaceHeight = inlineVideoHeight + PlayerControlsLayoutPolicy.embeddedHeight()
                        // Paint the video region black from the first composition.
                        // The surface overlay is zero-sized until onGloballyPositioned
                        // reports its bounds, and the surrounding Column is light; without
                        // this the whole player flashes a white/blank area on open and
                        // whenever the task or file is switched.
                        Box(Modifier.fillMaxWidth().height(playbackSurfaceHeight).background(Color.Black).onGloballyPositioned { coordinates ->
                            val position = coordinates.positionInRoot()
                            inlineVideoPosition = IntOffset(position.x.toInt(), position.y.toInt())
                            inlineVideoSize = coordinates.size
                        })
                        if (showEd2kSearchPanel) Card(
                            Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("电驴搜索", style = MaterialTheme.typography.bodyMedium)
                                Text(ed2kSearchState, style = MaterialTheme.typography.bodySmall)
                                LazyColumn(Modifier.heightIn(max = 240.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(ed2kSearchResults, key = { it.link }) { result ->
                                        Card(Modifier.fillMaxWidth().clickable {
                                            showEd2kSearchPanel = false
                                            runCatching { Ed2kTransferEngine.stopSearch() }
                                            switchToEd2kResult(result.link, result.name)
                                        }) {
                                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(result.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                                Text("${bytes(result.size)} · 来源 ${result.sources} · 完整来源 ${result.completeSources}", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (current.source.startsWith("magnet:", ignoreCase = true)) {
                            TextButton(onClick = {
                                if (showEd2kSearchPanel) resumeMagnetSearch() else fallbackConfirmationVisible = true
                            }) {
                                Text(if (showEd2kSearchPanel) "使用磁力搜索此资源" else "通过电驴搜索此资源")
                            }
                        }
                        val downloadingTask = TorrentTasks.isDownloading(current)
                        val statusText = current.unplayableReason.ifBlank { current.status }
                        val compactStatus = statusText.length <= 12
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(activeFile?.path?.substringAfterLast('/') ?: "正在准备文件信息…", Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    IconButton(onClick = {
                                        when {
                                            current.pendingFileSelection != null -> TorrentTasks.applyPendingFileSelection(current)
                                            downloadingTask -> TorrentTasks.stopDownload(current)
                                            current.selected.isEmpty() -> playerMessage = "请至少选择一个要下载的文件"
                                            current.download && (current.paused || current.queued) -> {
                                                val index = current.selected.singleOrNull()
                                                    ?: current.playingIndex.takeIf { it in current.selected }
                                                    ?: current.selected.first()
                                                TorrentTasks.downloadFile(current, index)
                                            }
                                            else -> {
                                                val index = current.selected.singleOrNull()
                                                    ?: current.playingIndex.takeIf { it in current.selected }
                                                    ?: current.selected.first()
                                                releasePlayer()
                                                TorrentTasks.downloadFile(current, index)
                                            }
                                        }
                                    }, enabled = !current.moving && !current.stopping && !current.clearing, modifier = Modifier.size(36.dp)) {
                                        val applyingSelection = current.pendingFileSelection != null
                                        Icon(Icons.Default.Download, if (applyingSelection) "应用文件选择并下载" else if (downloadingTask) "停止下载" else "下载", tint = if (downloadingTask && !applyingSelection) Color(0xFFE53935) else Color(0xFF263238), modifier = Modifier.size(20.dp))
                                    }
                                    IconButton(onClick = {
                                        deleteFileIndex = (current.pendingFileSelection ?: current.selected).singleOrNull()
                                            ?: current.playingIndex.takeIf { index -> current.files.any { it.index == index } }
                                            ?: current.files.firstOrNull()?.index
                                            ?: -1
                                        deleteDialog = true
                                    }, enabled = current.files.any { it.index !in current.deletedFiles }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Default.Delete, "删除当前文件", tint = Color(0xFF263238), modifier = Modifier.size(20.dp))
                                    }
                                    IconButton(onClick = { networkDiagnosticsVisible = true }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Default.Wifi, "查看实时网络诊断", tint = Color(0xFF263238), modifier = Modifier.size(20.dp))
                                    }
                                    if (current.files.isEmpty() || current.peers == 0 && !current.complete) {
                                        IconButton(onClick = { TorrentTasks.retryDiscovery(current) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Refresh, "重新解析 / 连接", tint = Color(0xFF263238), modifier = Modifier.size(18.dp)) }
                                    }
                                }
                                activeFile?.let { file ->
                                    val displayedDone = if (current.complete && file.index in current.selected) file.size else file.done
                                    val fraction = (displayedDone.toFloat() / file.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val fileRate = current.rateForFile(file.index)
                                    val displayedRate = fileRate?.let {
                                        DownloadTaskEstimate.currentSpeed(
                                            it.bytesPerSecond,
                                            "downloading",
                                            it.lastProgressAtElapsedMs,
                                            android.os.SystemClock.elapsedRealtime()
                                        )
                                    } ?: 0L
                                    val knownFacts = mediaFactsFor(StoredVideos.fileSource(current, file), current, file)
                                    val duration = player?.duration?.takeIf { it > 0 } ?: knownFacts.first
                                    val height = player?.videoSize?.height?.takeIf { it > 0 } ?: knownFacts.second
                                    // 未下载完成且仍有有效速率时才估算剩余时间；已完成任务不显示。
                                    val remainingSeconds = if (!current.complete && displayedDone < file.size) {
                                        DownloadTaskEstimate.remainingSeconds(file.size, displayedDone, displayedRate)
                                    } else null
                                    val remaining = remainingSeconds?.let {
                                        formatTime(it.coerceAtMost(Long.MAX_VALUE / 1_000L) * 1_000L)
                                    }
                                    Text("${bytes(displayedDone)} / ${bytes(file.size)}（${"%.1f".format(fraction * 100)}%） · 下载 ${bytes(displayedRate)}/秒", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 10.sp, color = Color(0xFF444444))
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text("${if (duration > 0) formatTime(duration) else "时长读取中"} · ${if (height > 0) "${height}P" else "分辨率读取中"}${if (remaining != null) " · 剩余 $remaining" else ""}", Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 10.sp, color = Color(0xFF444444))
                                        if (compactStatus) Text(statusText, maxLines = 1, fontSize = 10.sp, color = if (current.unplayableReason.isBlank()) Color(0xFF607D8B) else MaterialTheme.colorScheme.error)
                                    }
                                }
                                if (!compactStatus) {
                                    Text(statusText, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 10.sp, color = if (current.unplayableReason.isBlank()) Color(0xFF607D8B) else MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        if (current.files.isNotEmpty()) {
                            val visibleFiles = current.files.filter { it.index !in current.deletedFiles }.let { if (videoOnly) it.filter { file -> file.video } else it }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("文件 ${current.files.size} 项 · 视频 ${current.files.count { it.video }} 项", Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                IconButton(onClick = { copyTaskMagnet(current) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.ContentCopy, "复制磁力链接", tint = Color(0xFF263238), modifier = Modifier.size(20.dp)) }
                                IconButton(onClick = {
                                    if (torrentFavorite) {
                                        LibraryStore.removeTorrentFavorite(this@PlayerActivity, current.source)
                                        torrentFavorite = false
                                    } else {
                                        torrentFavoriteName = current.title
                                        showTorrentFavoriteDialog = true
                                    }
                                }, modifier = Modifier.size(36.dp)) {
                                    Icon(if (torrentFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (torrentFavorite) "取消收藏解析结果" else "收藏解析结果", tint = if (torrentFavorite) Color(0xFFE53935) else Color(0xFF263238), modifier = Modifier.size(20.dp))
                                }
                                TextButton(onClick = { videoOnly = !videoOnly }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text(if (videoOnly) "仅视频 ✓" else "仅视频", maxLines = 1, style = MaterialTheme.typography.labelMedium, color = if (videoOnly) MaterialTheme.colorScheme.primary else Color(0xFF263238)) }
                                TextButton(onClick = { fileDialog = true }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("选择", maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                            }
                            val fileListState = rememberLazyListState()
                            Card(
                                Modifier.fillMaxWidth().border(1.dp, Color(0xFF616161), RoundedCornerShape(4.dp)),
                                shape = RoundedCornerShape(4.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Row(Modifier.fillMaxWidth().heightIn(max = FILE_LIST_MAX_HEIGHT)) {
                                    LazyColumn(
                                        Modifier.weight(1f).heightIn(max = FILE_LIST_MAX_HEIGHT),
                                        state = fileListState
                                    ) {
                                        items(visibleFiles, key = { it.index }) { file ->
                                            val fileName = file.path.substringAfterLast('/')
                                            val fileDownloading = downloadingTask && file.index in current.selected
                                            val fileSource = StoredVideos.fileSource(current, file)
                                            val fileFavorite = fileSource in favoriteSources
                                            Row(Modifier.fillMaxWidth().heightIn(min = FILE_LIST_ROW_MIN_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
                                                // 每行文件独立：点选只切换正在播放的文件，不改动其他文件的下载选择。
                                                RadioButton(selected = file.index == checkedPlaybackFileIndex, enabled = file.video, onClick = { if (file.video) switchVideo(current, file.index) })
                                                Column(Modifier.weight(1f).clickable(enabled = file.video) {
                                                    if (current.playingIndex != file.index) switchVideo(current, file.index)
                                                }) {
                                                    Text(fileName, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                                    Text("${bytes(file.done)} / ${bytes(file.size)}", style = MaterialTheme.typography.labelSmall)
                                                }
                                                IconButton(onClick = {
                                                    if (fileFavorite) {
                                                        LibraryStore.removeFavoriteBySource(this@PlayerActivity, fileSource)
                                                        favoriteSources = favoriteSources - fileSource
                                                    } else {
                                                        LibraryStore.addFavorite(this@PlayerActivity, fileName, fileSource)
                                                        favoriteSources = favoriteSources + fileSource
                                                    }
                                                }, modifier = Modifier.size(36.dp)) { Icon(if (fileFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (fileFavorite) "取消收藏此文件：$fileName" else "收藏此文件：$fileName", tint = if (fileFavorite) Color(0xFFE53935) else Color(0xFF263238), modifier = Modifier.size(20.dp)) }
                                                IconButton(onClick = { copyFileMagnet(current, file) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.ContentCopy, "复制磁力：$fileName", tint = Color(0xFF263238), modifier = Modifier.size(20.dp)) }
                                                if (file.video) IconButton(onClick = { switchVideo(current, file.index) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.PlayArrow, "播放此文件：$fileName", tint = Color(0xFF263238), modifier = Modifier.size(22.dp)) }
                                                IconButton(onClick = {
                                                    if (fileDownloading) TorrentTasks.stopFileDownload(current, file.index)
                                                    else TorrentTasks.downloadFile(current, file.index)
                                                }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Download, if (fileDownloading) "停止下载此文件：$fileName" else "仅下载此文件：$fileName", tint = if (fileDownloading) Color(0xFFE53935) else Color(0xFF263238), modifier = Modifier.size(20.dp)) }
                                                IconButton(onClick = { deleteFileIndex = file.index; deleteDialog = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Delete, "删除此文件：$fileName", tint = Color(0xFF263238), modifier = Modifier.size(20.dp)) }
                                            }
                                        }
                                    }
                                    if (visibleFiles.size > 4) {
                                        BoxWithConstraints(
                                            Modifier.width(18.dp).fillMaxHeight().padding(vertical = 8.dp)
                                                .pointerInput(visibleFiles.size) {
                                                    var dragTargetIndex = fileListState.firstVisibleItemIndex
                                                    var accumulatedItemDelta = 0f
                                                    detectDragGestures(onDragStart = {
                                                        dragTargetIndex = fileListState.firstVisibleItemIndex
                                                        accumulatedItemDelta = 0f
                                                    }) { change, dragAmount ->
                                                        change.consume()
                                                        val total = fileListState.layoutInfo.totalItemsCount
                                                        val travel = size.height.toFloat().coerceAtLeast(1f)
                                                        accumulatedItemDelta += dragAmount.y / travel * total
                                                        val deltaItems = accumulatedItemDelta.toInt()
                                                        if (deltaItems != 0) {
                                                            accumulatedItemDelta -= deltaItems
                                                            dragTargetIndex = (dragTargetIndex + deltaItems).coerceIn(0, (total - 1).coerceAtLeast(0))
                                                            this@PlayerActivity.lifecycleScope.launch { fileListState.scrollToItem(dragTargetIndex) }
                                                        }
                                                    }
                                                }
                                        ) {
                                            val total = fileListState.layoutInfo.totalItemsCount.coerceAtLeast(1)
                                            val visibleCount = fileListState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
                                            val thumbHeight = (maxHeight * visibleCount / total).coerceAtLeast(28.dp)
                                            val maxTravel = (maxHeight - thumbHeight).coerceAtLeast(0.dp)
                                            val fraction = fileListState.firstVisibleItemIndex.toFloat() / (total - visibleCount).coerceAtLeast(1)
                                            Box(Modifier.align(Alignment.TopCenter).offset(y = maxTravel * fraction).width(6.dp).height(thumbHeight).background(Color(0xFF424242), RoundedCornerShape(4.dp)))
                                        }
                                    }
                                }
                            }
                        }
                        Text("${if (current.cancelled) "任务已取消" else if (current.paused) "任务已暂停" else if (current.queued) "任务排队中" else if (current.complete) "文件已校验保存" else "后台任务持续运行"} · ${current.folder.absolutePath}", maxLines = 2, style = MaterialTheme.typography.labelSmall)
                        if (deleteDialog) {
                            val fileToDelete = current.files.firstOrNull { it.index == deleteFileIndex && it.index !in current.deletedFiles }
                            AlertDialog(onDismissRequest = { deleteDialog = false },
                                title = { Text("删除所选文件？") },
                                text = { Text(fileToDelete?.let { "将永久删除“${it.path.substringAfterLast('/')}”。同一磁力任务中的其他文件会保留。" } ?: "没有可删除的文件。") },
                                confirmButton = { TextButton(enabled = fileToDelete != null, onClick = {
                                    val index = fileToDelete?.index ?: return@TextButton
                                    requested = false
                                    releasePlayer()
                                    TorrentTasks.deleteFileWhenDetached(current, index)
                                    deleteDialog = false
                                    finish()
                                }) { Text("删除文件") } },
                                dismissButton = { TextButton(onClick = { deleteDialog = false }) { Text("取消") } })
                        }
                        if (networkDiagnosticsVisible) AlertDialog(
                            onDismissRequest = { networkDiagnosticsVisible = false },
                            title = { Text("实时网络诊断") },
                            text = {
                                val read = current.readState
                                val activeFile = current.files.firstOrNull { it.index == current.playingIndex }
                                Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text("资源：${current.title}", style = MaterialTheme.typography.bodySmall)
                                    Text("阶段：${current.discoveryStage} · 状态：${current.networkMessage.ifBlank { current.status }}")
                                    Text("连接：${current.connectionCount} · 节点：${current.peers} · 种子：${current.seeds} · DHT：${current.dhtNodes}")
                                    Text("下载：${bytes(networkDiagnosticSnapshot.downloadRate.toLong())}/秒 · 上传：${bytes(networkDiagnosticSnapshot.uploadRate.toLong())}/秒 · 累计接收：${bytes(current.payloadBytes)}")
                                    Text("传输：${if (current.outgoingUtp) "uTP" else "TCP / 混合"} · 连接上限：${networkDiagnosticSnapshot.connectionLimit.takeIf { it > 0 } ?: "未知"}")
                                    activeFile?.let { file ->
                                        Text("播放文件：${file.path.substringAfterLast('/')}")
                                        Text("分片读取：${read?.let { "piece ${it.piece}, block ${it.block} · ${it.stage} · 覆盖节点 ${if (it.peersWithPiece < 0) "未知" else it.peersWithPiece}" } ?: "当前无等待读取"}")
                                    }
                                    Text("当前 announce Tracker：${networkDiagnosticSnapshot.currentTracker.ifBlank { "引擎暂未报告" }}")
                                    Text("已配置 Tracker：${networkDiagnosticSnapshot.trackers.size}（不代表都已连接）", style = MaterialTheme.typography.titleSmall)
                                    networkDiagnosticSnapshot.trackers.take(20).forEach { (url, verified) ->
                                        Text("${if (verified) "引擎标记 verified" else "引擎未标记 verified"} · $url", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text("Web seed：${networkDiagnosticSnapshot.webSeeds.size}", style = MaterialTheme.typography.titleSmall)
                                    networkDiagnosticSnapshot.webSeeds.take(10).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                                    Text("已连接节点：${networkDiagnosticSnapshot.peers.size}", style = MaterialTheme.typography.titleSmall)
                                    networkDiagnosticSnapshot.peers.forEach { peer ->
                                        Text("${peer.address} · ${peer.client.ifBlank { "未知客户端" }} · ↓ ${bytes(peer.downloadRate.toLong())}/秒 · ↑ ${bytes(peer.uploadRate.toLong())}/秒", style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (networkDiagnosticSnapshot.error.isNotBlank()) Text("引擎错误：${networkDiagnosticSnapshot.error}", color = MaterialTheme.colorScheme.error)
                                    Text("每秒自动刷新", style = MaterialTheme.typography.labelSmall)
                                }
                            },
                            confirmButton = { TextButton(onClick = { networkDiagnosticsVisible = false }) { Text("关闭") } }
                        )
                    }
                    }
                }
                }
                val density = LocalDensity.current
                val inlineWidth = with(density) { inlineVideoSize.width.toDp() }
                val inlineHeight = with(density) { inlineVideoSize.height.toDp() }
                VideoSurface(
                    modifier = if (fullscreen || floating) Modifier.fillMaxSize() else Modifier
                        .offset { inlineVideoPosition }
                        .size(inlineWidth, inlineHeight),
                    onQuality = { qualityDialog = true },
                    onFiles = { fileDialog = true }
                )
                }
                if (current != null) {
                        if (showTorrentFavoriteDialog) AlertDialog(
                            onDismissRequest = { showTorrentFavoriteDialog = false },
                            title = { Text("收藏解析结果") },
                            text = { OutlinedTextField(
                                value = torrentFavoriteName,
                                onValueChange = { torrentFavoriteName = it },
                                label = { Text("收藏名称") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            ) },
                            confirmButton = { TextButton(onClick = {
                                LibraryStore.addTorrentFavorite(this@PlayerActivity, torrentFavoriteName, current.source)
                                torrentFavorite = true
                                showTorrentFavoriteDialog = false
                            }, enabled = torrentFavoriteName.isNotBlank()) { Text("保存收藏") } },
                            dismissButton = { TextButton(onClick = { showTorrentFavoriteDialog = false }) { Text("取消") } }
                        )
                        if (fileDialog) AlertDialog(onDismissRequest = { fileDialog = false }, title = {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("文件列表", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { fileDialog = false }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                    Text("返回", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }, text = {
                            Column {
                                Text("已下载的视频（含未完成）")
                                LazyColumn(Modifier.heightIn(max = 140.dp)) {
                                    items(StoredVideos.queue(current), key = { it.first.id + ":" + it.second.index }) { row ->
                                        TextButton(onClick = { openStored(row.first, row.second); fileDialog = false }) { Text(row.second.path.substringAfterLast('/')) }
                                    }
                                }
                                Text("当前链接文件")
                                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                                    items(current.files.filter { it.index !in current.deletedFiles }) { file ->
                                        val fileName = file.path.substringAfterLast('/')
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            RadioButton(selected = file.index == checkedPlaybackFileIndex, enabled = file.video, onClick = { if (file.video) { switchVideo(current, file.index); fileDialog = false } })
                                            Text(fileName, Modifier.weight(1f).clickable(enabled = file.video) {
                                                if (current.playingIndex != file.index) switchVideo(current, file.index)
                                                fileDialog = false
                                            }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                            IconButton(onClick = { copyFileMagnet(current, file) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.ContentCopy, "复制磁力：$fileName", tint = Color(0xFF263238), modifier = Modifier.size(20.dp)) }
                                            if (file.video) IconButton(onClick = { switchVideo(current, file.index); fileDialog = false }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.PlayArrow, "切换播放：$fileName", tint = Color(0xFF263238), modifier = Modifier.size(22.dp)) }
                                            val fileDownloading = current.selected.contains(file.index) && TorrentTasks.isDownloading(current)
                                            IconButton(onClick = {
                                                if (fileDownloading) TorrentTasks.stopFileDownload(current, file.index)
                                                else TorrentTasks.downloadFile(current, file.index)
                                            }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Download, if (fileDownloading) "停止下载此文件：$fileName" else "仅下载此文件：$fileName", tint = if (fileDownloading) Color(0xFFE53935) else Color(0xFF263238), modifier = Modifier.size(20.dp)) }
                                        }
                                    }
                                }
                            }
                        }, confirmButton = { TextButton(onClick = { fileDialog = false }) { Text("完成") } })
                    if (qualityDialog) AlertDialog(onDismissRequest = { qualityDialog = false }, title = { Text("播放画质") }, text = {
                        Column {
                            Text("默认原画质。720p / 480p 仅选择文件中已有的视频轨道；单画质磁力无法靠缩小画面减少下载量。")
                            val availableHeights=listOf(0,720,480).filter { h -> h==0 || (player as? ExoPlayer)?.currentTracks?.groups?.any { group -> group.type==C.TRACK_TYPE_VIDEO && (0 until group.length).any { group.isTrackSupported(it) && group.getTrackFormat(it).height in 1..h } }==true }
                            for (height in availableHeights) TextButton(onClick = { selectQuality(height); qualityDialog = false }) { Text(if (height == 0) "原画质" else "${height}p") }
                        }
                    }, confirmButton = { TextButton(onClick = { qualityDialog = false }) { Text("关闭") } })
                    if (fallbackConfirmationVisible) AlertDialog(
                        onDismissRequest = { fallbackConfirmationVisible = false },
                        title = { Text("改用电驴网络搜索？") },
                        text = { Text("当前磁力任务会暂停并保留进度，然后打开电驴搜索。选择结果后仍使用当前播放器播放。按返回键回到磁力任务，可继续或重试磁力下载。") },
                        confirmButton = { TextButton(onClick = {
                            val query = current.ed2kFallbackQuery.ifBlank { current.title }
                            fallbackConfirmationVisible = false
                            TorrentTasks.pause(current)
                            ed2kSearchResults = emptyList()
                            ed2kSearchState = "正在连接电驴网络"
                            showEd2kSearchPanel = true
                        }) { Text("开始搜索") } },
                        dismissButton = { TextButton(onClick = { fallbackConfirmationVisible = false }) { Text("取消") } }
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("play-requested", requested)
        outState.putBoolean("autoplay", autoPlay)
        outState.putLong("position", player?.currentPosition ?: savedPosition)
        outState.putLong("effective-playback-ms", effectivePlaybackMs)
        outState.putFloat("speed", speed)
        outState.putBoolean("fullscreen", fullscreen)
        super.onSaveInstanceState(outState)
    }
    /** TC-043.4: restore embedded controls and the timeline after device rotation. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateSystemBars()
        showEmbeddedControls()
    }
    private fun requestPlayback(play: Boolean) {
        autoPlay = play; requested = true
        task?.let { current ->
            if (play && (current.paused || current.cancelled)) TorrentTasks.resume(current)
            if (current.selectionPaused) {
                val file = current.files.firstOrNull { it.index == current.playingIndex && it.video && it.index !in current.deletedFiles }
                    ?: current.files.firstOrNull { it.video }
                if (file != null) TorrentTasks.playFile(current, file.index)
            }
        }
        if (player != null) { if (play) player?.play() else player?.pause() }
    }
    private fun switchVideo(task: TorrentTask, index: Int) {
        releasePlayer(); savedPosition = CachePlaybackPolicy.resumePosition(
            LibraryStore.playbackPosition(this, task.id, index),
            LibraryStore.playbackDuration(this, task.id, index)
        ); retryAfter = 0
        val file = task.files.firstOrNull { it.index == index && it.video && it.index !in task.deletedFiles }
        if (file != null && StoredVideos.verifiedLocalFile(task, file) != null) {
            TorrentTasks.playLocalFile(task, index)
        } else {
            TorrentTasks.switchStreamFile(task, index)
        }
        requested = true; autoPlay = true
    }
    private fun switchToEd2kResult(source: String, title: String) {
        val previous = task ?: return
        releasePlayer()
        if (attached) {
            previous.viewers = (previous.viewers - 1).coerceAtLeast(0)
            attached = false
        }
        TorrentTasks.pause(previous)
        runCatching { TorrentTasks.obtain(this, source, title, false) }
            .onSuccess { next ->
                task = next
                savedPosition = 0L
                stableDurationKey = ""
                stableDurationMs = 0L
                retryAfter = 0L
                playerMessage = ""
                autoCacheRetained = false
                requested = true
                autoPlay = true
                next.viewers++
                attached = true
                if (next.paused || next.cancelled) TorrentTasks.resume(next)
                TorrentTasks.schedule()
            }
            .onFailure { error -> playerMessage = "无法切换到所选电驴资源：${error.localizedMessage.orEmpty()}" }
    }
    private fun startPlayback(task: TorrentTask, file: TaskFile, forceSoftware: Boolean = false) {
        val verifiedPath = StoredVideos.verifiedLocalFile(task, file)
        val localFile = verifiedPath ?: File(task.folder, file.path)
        val verifiedBytes = if (task.complete && file.index in task.selected) file.size else file.done
        val verifiedLocalFile = verifiedPath != null && CachePlaybackPolicy.useVerifiedLocalFile(file.size, verifiedBytes, true, localFile.length())
        val isMatroska = MediaFormats.extension(file.path) == "mkv"
        val shouldProbeLocalAudio = verifiedLocalFile && !isMatroska && !forceSoftware && !MediaFormats.useSoftware(file.path)
        if (!shouldProbeLocalAudio) {
            invalidatePendingAudioProbe()
            startPlaybackResolved(task, file, forceSoftware, localFile, verifiedLocalFile, hasAudioTrackWithoutDecoder = false)
            return
        }

        val probeKey = listOf(task.id, file.index, localFile.absolutePath, localFile.length(), localFile.lastModified()).joinToString(":")
        if (pendingAudioProbeKey == probeKey) return
        invalidatePendingAudioProbe()
        val generation = playbackStartGeneration
        pendingAudioProbeKey = probeKey
        playerMessage = "正在检查本地音轨，准备播放器"
        pendingAudioProbeJob = lifecycleScope.launch {
            val hasAudioTrackWithoutDecoder = withContext(Dispatchers.IO) {
                MediaFormats.hasAudioTrackWithoutPlatformDecoder(localFile)
            }
            if (generation != playbackStartGeneration || isFinishing || isDestroyed || this@PlayerActivity.task !== task || task.playingIndex != file.index) return@launch
            pendingAudioProbeKey = null
            pendingAudioProbeJob = null
            runCatching {
                startPlaybackResolved(task, file, forceSoftware, localFile, verifiedLocalFile, hasAudioTrackWithoutDecoder)
            }.onFailure {
                releasePlayer()
                playerMessage = "播放器准备失败：${it.localizedMessage}"
                retryAfter = System.currentTimeMillis() + 3000
            }
        }
    }

    private fun startPlaybackResolved(
        task: TorrentTask,
        file: TaskFile,
        forceSoftware: Boolean,
        localFile: File,
        verifiedLocalFile: Boolean,
        hasAudioTrackWithoutDecoder: Boolean
    ) {
        task.playbackFailed = false
        playerMessage = ""
        val isMatroska = MediaFormats.extension(file.path) == "mkv"
        // Keep MKV on LibVLC before and after download completion. Switching a
        // completed file to Media3 can silently drop an audio track that LibVLC
        // decoded during streaming, even when Media3 reports no playback error.
        // For other completed containers, route detected unsupported audio codecs
        // through LibVLC after the local-file probe.
        val realMedia = forceSoftware || MediaFormats.useSoftware(file.path) || isMatroska || hasAudioTrackWithoutDecoder
        if (verifiedLocalFile) lifecycleScope.launch(Dispatchers.IO) {
            val facts = MediaFacts.probeLocalFile(localFile)
            if (facts.first > 0L || facts.second > 0) {
                MediaFacts.save(this@PlayerActivity, StoredVideos.fileSource(task, file), facts.first, facts.second)
                withContext(Dispatchers.Main) {
                    if (!isFinishing && this@PlayerActivity.task === task && task.playingIndex == file.index) durationCacheKey = ""
                }
            }
        }
        // Keep task playback diagnostics aligned with the actual data source.
        task.playbackFromLocalFile = verifiedLocalFile
        task.streaming = !verifiedLocalFile
        val media: Player = if (realMedia) VlcTorrentPlayer(this, task, file, verifiedLocalFile, forceSoftware) else ExoPlayer.Builder(this)
            .setRenderersFactory(androidx.media3.exoplayer.DefaultRenderersFactory(this).setEnableDecoderFallback(true))
            .setSeekBackIncrementMs(15000).setSeekForwardIncrementMs(15000)
            // TorrentFileDataSource only returns verified pieces, so permit playback
            // as soon as the extractor has enough bytes to produce its first sample.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1_000, 30_000, 0, 0).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(
                if (verifiedLocalFile) DefaultDataSource.Factory(this)
                else DataSource.Factory { Ed2kLink.parse(task.source)?.let { link ->
                    Ed2kFileDataSource(link, File(task.folder, file.path), file.size)
                } ?: TorrentFileDataSource(
                    { task.handle }, { task.engine?.cacheFlushGeneration ?: -1L }, task.nativeLock, task.pieceAvailabilitySignal,
                    startupRangeEnd = { task.streamRangeEnd.takeIf { task.streaming && task.sequentialStartupActive } },
                    startupRangeStart = { task.streamRangeStart.takeIf { task.streaming && task.sequentialStartupActive } },
                    onOpenPosition = { offset, piece ->
                        task.recordReadPosition(offset, piece)
                        if (piece != task.lastSeekPiece) TorrentTasks.prioritizeReadPosition(task, offset)
                    },
                    onReadPosition = { offset, piece ->
                        task.recordReadPosition(offset, piece)
                        if (piece != task.lastSeekPiece) TorrentTasks.prioritizeReadPosition(task, offset)
                    },
                    onReadState = { offset, piece, block, safe, peers, stage ->
                        task.updateReadState(offset, piece, block, safe, peers, stage)
                    },
                    onReadTimeout = { piece, block -> TorrentTasks.recoverBlockedRead(task, piece, block) },
                    startupPayloadRate = { task.payloadRate },
                    fileIndex = { task.playingIndex }
                ) }
            )).build()
        var playedOnce = false
        val restoredTrackTypes = mutableSetOf<Int>()
        task.renderedFrameAt = 0L
        media.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                if (media is ExoPlayer) {
                    listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT).forEach { type ->
                        if (type !in restoredTrackTypes && restoreTrackPreference(media, task, file, type)) restoredTrackTypes += type
                    }
                }
            }
            override fun onRenderedFirstFrame() {
                if (player === media && task.renderedFrameAt == 0L) task.renderedFrameAt = System.currentTimeMillis()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    playedOnce = true
                    if (task.playbackAt == 0L) task.playbackAt = System.currentTimeMillis()
                    playerMessage = "正在播放：${file.path}"
                    val source = StoredVideos.fileSource(task, file)
                    MediaFacts.save(this@PlayerActivity, source, media.duration, media.videoSize.height)
                    durationCacheKey = ""
                    LibraryStore.addPlayback(this@PlayerActivity, file.path.substringAfterLast('/'), source,
                        CachePlaybackPolicy.resumePosition(savedPosition, media.duration), media.duration.coerceAtLeast(0))
                    // Some device decoders accept audio but silently reject the video codec.
                    // Retry once with LibVLC if audio plays without a video frame or dimensions.
                    if (media !is VlcTorrentPlayer && MediaFormats.isVideo(file.path)) {
                        window.decorView.postDelayed({
                            if (player === media && !isDestroyed && media.isPlaying && media.videoSize.height <= 0) {
                                savedPosition = media.currentPosition.coerceAtLeast(0L)
                                playerMessage = "Switching video decoder"
                                releasePlayer()
                                startPlayback(task, file, forceSoftware = true)
                            }
                        }, 8_000L)
                    }
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                MediaFacts.save(this@PlayerActivity, StoredVideos.fileSource(task, file), media.duration, videoSize.height)
                durationCacheKey = ""
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (player !== media) return
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        if (playedOnce) task.rebufferCount++
                        if (media.playWhenReady) {
                            playerMessage = waitingPlaybackMessage(task, file, task.renderedFrameAt > 0L)
                        }
                    }
                    Player.STATE_READY -> if (media.playWhenReady && task.renderedFrameAt > 0L) {
                        playerMessage = "正在播放：${file.path}"
                    }
                }
            }
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                // Treat every completed seek as a BT scheduling event too. The
                // embedded controls and hardware/keyboard seek paths can differ
                // in how they deliver scrub callbacks, while Media3 reports the
                // final seek position consistently here.
                if (reason == Player.DISCONTINUITY_REASON_SEEK && !task.playbackFromLocalFile) {
                    TorrentTasks.prioritizeSeek(task, newPosition.positionMs, media.duration.coerceAtLeast(0L))
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                // Release outside ExoPlayer's callback; stale callbacks must not clear a new player.
                window.decorView.post {
                    if (player === media && !isDestroyed) {
                        savedPosition = media.currentPosition
                        // The torrent data source reports its own close/supersede as an
                        // IOException while the player swaps readers (seek, re-prepare).
                        // That is not a media failure; tearing the player down here used
                        // to feed an endless error -> retry -> cancel loop.
                        val supersededByApp = generateSequence(error as Throwable?) { it.cause }
                            .mapNotNull { it.message }
                            .any { m -> m.contains("cancelled") || m.contains("superseded") || m.contains("取消") || m.contains("已关闭") }
                        if (supersededByApp) return@post
                        // Only a real read-timeout exception means the swarm stalled.
                        // The old timestamp heuristic kept re-classifying every later
                        // "cancelled" error as a stall, which re-prepared the player
                        // in a loop and never let a blocking piece read finish.
                        val stalledRead = generateSequence(error as Throwable?) { it.cause }
                            .filterIsInstance<TorrentBlockWaitTimeoutException>().firstOrNull()
                        if (stalledRead != null) {
                            if (media is ExoPlayer) {
                                retryStalledTorrentRead(media, task, stalledRead)
                            } else {
                                task.playbackFailed = false
                                playerMessage = "\u5206\u7247 ${stalledRead.piece} / \u5757 ${stalledRead.block} \u7b49\u5f85\u8d85\u65f6\uff0c\u5df2\u91cd\u65b0\u8bf7\u6c42\uff0c\u6b63\u5728\u81ea\u52a8\u91cd\u8bd5"
                                retryAfter = System.currentTimeMillis() + 1_000L
                                releasePlayer()
                            }
                            return@post
                        }
                        val localRetryKey = "${task.id}:${file.index}"
                        val completeLocalCopy = StoredVideos.verifiedLocalFile(task, file) != null
                        if (CachePlaybackPolicy.retryFailedStreamFromLocalFile(
                                isAlreadyLocal = task.playbackFromLocalFile,
                                completeLocalCopyExists = completeLocalCopy,
                                alreadyRetried = localRetryKey in verifiedLocalRetryAttempts
                            )) {
                            verifiedLocalRetryAttempts += localRetryKey
                            releasePlayer()
                            requested = true
                            autoPlay = true
                            playerMessage = "已下载完整文件，正在改用本地文件播放"
                            startPlayback(task, file, forceSoftware = MediaFormats.useSoftware(file.path))
                            return@post
                        }
                        if (media !is VlcTorrentPlayer && error.errorCode in 3000..4999 && MediaFormats.shouldRetryWithSoftware(file.path)) {
                            releasePlayer()
                            playerMessage = "正在尝试兼容解码：${file.path}"
                            startPlayback(task, file, forceSoftware = true)
                            return@post
                        }
                        if (error.errorCode >= 3000 || media is VlcTorrentPlayer) requested = false
                        playerMessage = error.message?.takeIf { it.isNotBlank() } ?: "播放失败：${error.errorCodeName}；可重试或返回"
                        task.playbackFailed = true
                        // A streaming task must keep fetching: the read path waits
                        // for verified pieces instead of failing, and pausing the
                        // torrent here would strand every later read forever.
                        if (!task.download && !task.streaming) TorrentTasks.pause(task)
                        TorrentTasks.schedule()
                        retryAfter = System.currentTimeMillis() + 3000
                        releasePlayer()
                    }
                }
            }
        })
        player = media
        media.volume = appPlaybackVolume
        if (!realMedia) {
            val directory = file.path.substringBeforeLast('/', "")
            val subtitleItems = task.files.filter { candidate ->
                candidate.path.substringBeforeLast('/', "") == directory &&
                    (!verifiedLocalFile || StoredVideos.verifiedLocalFile(task, candidate) != null) &&
                    candidate.path.substringAfterLast('.', "").lowercase() in setOf("srt", "vtt")
            }.map { subtitle ->
                val mime = if (subtitle.path.endsWith(".vtt", true)) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                val subtitleFile = StoredVideos.verifiedLocalFile(task, subtitle) ?: File(task.folder, subtitle.path)
                MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subtitleFile))
                    .setMimeType(mime).setLanguage("und").setSelectionFlags(C.SELECTION_FLAG_AUTOSELECT).build()
            }
            val item = MediaItem.Builder().setMediaId(file.path).setUri(Uri.fromFile(localFile))
                .setSubtitleConfigurations(subtitleItems).build()
            media.setMediaItem(item)
        }
        if (media is ExoPlayer) media.trackSelectionParameters = media.trackSelectionParameters.buildUpon().setForceHighestSupportedBitrate(true).build()
        qualityHeight = 0
        media.seekTo(savedPosition); media.prepare(); media.setPlaybackSpeed(speed); media.playWhenReady = autoPlay
    }

    /** Read a small Matroska prefix through the verified-block source, never raw partial bytes. */
    private fun readVerifiedMatroskaDuration(task: TorrentTask, file: TaskFile): Long = runCatching {
        val byteLimit = minOf(file.size, 256L * 1024L)
        if (byteLimit <= 0L) return@runCatching 0L
        val source = TorrentFileDataSource(
            { task.handle }, { task.engine?.cacheFlushGeneration ?: -1L }, task.nativeLock, task.pieceAvailabilitySignal,
            startupRangeEnd = { task.streamRangeEnd.takeIf { task.streaming && task.sequentialStartupActive } },
            startupRangeStart = { task.streamRangeStart.takeIf { task.streaming && task.sequentialStartupActive } },
            onOpenPosition = { offset, piece ->
                task.recordReadPosition(offset, piece)
                if (piece != task.lastSeekPiece) TorrentTasks.prioritizeReadPosition(task, offset)
            },
            onReadPosition = { offset, piece ->
                task.recordReadPosition(offset, piece)
                if (piece != task.lastSeekPiece) TorrentTasks.prioritizeReadPosition(task, offset)
            },
            onReadState = { offset, piece, block, safe, peers, stage ->
                task.updateReadState(offset, piece, block, safe, peers, stage)
            },
            onReadTimeout = { piece, block -> TorrentTasks.recoverBlockedRead(task, piece, block) },
            startupPayloadRate = { task.payloadRate },
            fileIndex = { file.index }
        )
        try {
            source.open(DataSpec.Builder().setUri(Uri.fromFile(File(task.folder, file.path)))
                .setPosition(0L).setLength(byteLimit).build())
            val prefix = ByteArray(byteLimit.toInt())
            var offset = 0
            while (offset < prefix.size) {
                val count = source.read(prefix, offset, prefix.size - offset)
                if (count < 0) break
                offset += count
            }
            MediaFacts.probeMatroskaHeader(prefix.copyOf(offset)).first
        } finally {
            source.close()
        }
    }.getOrDefault(0L)
    private fun openStored(target: TorrentTask, file: TaskFile) {
        val current = task ?: return
        if (target === current) { switchVideo(current, file.index); return }
        startActivity(android.content.Intent(this, PlayerActivity::class.java)
            .putExtra("source", StoredVideos.fileSource(target, file)).putExtra("title", file.path.substringAfterLast('/')).putExtra("mode", "play"))
        finish()
    }
    private fun playNextStored() {
        val current = task ?: return
        val queue = StoredVideos.queue(current)
        val index = queue.indexOfFirst { it.first === current && it.second.index == current.playingIndex }
        val next = queue.getOrNull(index + 1)
        if (next != null) openStored(next.first, next.second)
        else android.widget.Toast.makeText(this, "没有下一个已下载的视频", android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun playPreviousStored() {
        val current = task ?: return
        val queue = StoredVideos.queue(current)
        val index = queue.indexOfFirst { it.first === current && it.second.index == current.playingIndex }
        val previous = queue.getOrNull(index - 1)
        if (previous != null) openStored(previous.first, previous.second)
        else android.widget.Toast.makeText(this, "没有上一个已下载的视频", android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun toggleFavorite() {
        val t=task ?: return;val f=t.files.firstOrNull { it.index==t.playingIndex }
        val link=f?.let { StoredVideos.fileSource(t,it) } ?: t.source
        val taskId = TorrentTasks.taskIdForSource(link)
        val fileIndex = f?.index
        val existing = LibraryStore.readFavorites(this).firstOrNull { entry ->
            val entryId = runCatching { TorrentTasks.taskIdForSource(entry.source) }.getOrNull()
            if (fileIndex != null) entryId == taskId && sourceFileIndex(entry.source) == fileIndex else entry.source == link
        }
        if(existing != null) LibraryStore.removeFavoriteBySource(this, existing.source)
        else LibraryStore.addFavorite(this,f?.path?.substringAfterLast('/') ?: t.title,link)
    }
    private fun isFavoriteLink(link: String): Boolean {
        val taskId = runCatching { TorrentTasks.taskIdForSource(link) }.getOrNull()
        val index = sourceFileIndex(link)
        return LibraryStore.readFavorites(this).any { entry ->
            if (taskId != null && index != null) {
                val entryId = runCatching { TorrentTasks.taskIdForSource(entry.source) }.getOrNull()
                entryId == taskId && sourceFileIndex(entry.source) == index
            } else entry.source == link
        }
    }

    private fun sourceFileIndex(source: String): Int? =
        Regex("(?i)[?&]so=(\\d+)(?:&|$)").find(source)?.groupValues?.get(1)?.toIntOrNull()
            ?: 0.takeIf { Ed2kLink.parse(source) != null }

    private fun selectQuality(height: Int) {
        val media = player as? ExoPlayer
        if (height == 0) { qualityHeight = 0; media?.let { it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).clearVideoSizeConstraints().setForceHighestSupportedBitrate(true).build() }; return }
        val groups=media?.currentTracks?.groups.orEmpty().filter { it.type==C.TRACK_TYPE_VIDEO }
        val candidate=groups.flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it } }
            .filter { (group,index) -> val f=group.getTrackFormat(index); f.height in 1..height || (f.height<=0 && f.width in 1..(height*16/9)) }
            .maxByOrNull { (group,index) -> group.getTrackFormat(index).height }
        if(candidate==null || media==null) return
        qualityHeight=height
        media.trackSelectionParameters=media.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .setForceHighestSupportedBitrate(false).setMaxVideoSize(height*16/9,height)
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(candidate.first.mediaTrackGroup,listOf(candidate.second))).build()

    }
    private fun copyTaskMagnet(current: TorrentTask) {
        Ed2kLink.parse(current.source)?.let { ed2k ->
            val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(ed2k.name, ed2k.canonicalUri))
            android.widget.Toast.makeText(this, "已复制电驴链接", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val extras = current.source.substringAfter('?', "").split('&').filter {
            it.startsWith("tr=", true) || it.startsWith("x.pe=", true) || it.startsWith("ws=", true) ||
                it.startsWith("xs=", true) || it.startsWith("as=", true)
        }.distinct().joinToString("") { "&$it" }
        val name = current.title.ifBlank { current.id }
        val link = "magnet:?xt=urn:btih:${current.id}&dn=${java.net.URLEncoder.encode(name, "UTF-8")}$extras"
        val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(name, link))
        android.widget.Toast.makeText(this, "已复制磁力链接", android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun copyFileMagnet(current: TorrentTask, file: TaskFile) {
        Ed2kLink.parse(current.source)?.let { ed2k ->
            val name = file.path.substringAfterLast('/')
            val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(name, ed2k.canonicalUri))
            android.widget.Toast.makeText(this, "已复制电驴链接", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val extras = current.source.substringAfter('?', "").split('&').filter {
            it.startsWith("tr=", true) || it.startsWith("x.pe=", true) || it.startsWith("ws=", true) ||
                it.startsWith("xs=", true) || it.startsWith("as=", true)
        }.distinct().joinToString("") { "&$it" }
        val link = "magnet:?xt=urn:btih:${current.id}&dn=${java.net.URLEncoder.encode(file.path.substringAfterLast('/'), "UTF-8")}&so=${file.index}$extras"
        val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(file.path.substringAfterLast('/'), link))
        android.widget.Toast.makeText(this, "已复制磁力链接（包含文件选择，需接收方支持）", android.widget.Toast.LENGTH_SHORT).show()
    }
    /** TC-043.1/TC-043.2: toggle immersive bounds without replacing the active player. */
    private fun changeFullscreen(enabled: Boolean) {
        if (enabled && !fullscreen) normalOrientation = resources.configuration.orientation
        fullscreen = enabled
        requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else if (normalOrientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        updateSystemBars()
        showEmbeddedControls()
    }
    private fun updateSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else controller.show(WindowInsetsCompat.Type.systemBars())
    }
    private fun enterFloating() {
        if (floating || pipRequested) return
        if (Build.VERSION.SDK_INT < 26 || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            playerMessage = "此设备不支持系统悬浮播放（需要 Android 8.0+ 与画中画支持）"
            return
        }
        try {
            pipRequested = true
            pipRequested = enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        } catch (error: Exception) { pipRequested = false; playerMessage = "无法进入悬浮播放，请检查系统画中画权限：${error.localizedMessage}" }
    }
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        floating = isInPictureInPictureMode
        pipRequested = false
        if (!floating) updateSystemBars()
    }
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (player?.playWhenReady == true && !isFinishing && !superseded) enterFloating()
    }
    private fun releasePlayer() {
        invalidatePendingAudioProbe()
        pendingTorrentReadRetry?.let(feedbackHandler::removeCallbacks)
        pendingTorrentReadRetry = null
        val old = player ?: return
        (old as? VlcTorrentPlayer)?.let { lastVlcDebug = it.debugInfo() }
        player = null
        savedPosition = old.currentPosition
        task?.let { current -> current.files.firstOrNull { it.index == current.playingIndex }?.let { file ->
            LibraryStore.addPlayback(this, file.path.substringAfterLast('/'), StoredVideos.fileSource(current, file), old.currentPosition, old.duration.coerceAtLeast(0))
        } }
        runCatching { old.stop() }
        runCatching { old.release() }
    }
    /** Retry a timed-out torrent block on the same ExoPlayer to keep controls and playback state stable. */
    private fun retryStalledTorrentRead(
        media: Player,
        task: TorrentTask,
        stalledRead: TorrentBlockWaitTimeoutException
    ) {
        if (player !== media) return
        task.playbackFailed = false
        savedPosition = media.currentPosition.coerceAtLeast(0L)
        playerMessage = "\u5206\u7247 ${stalledRead.piece} / \u5757 ${stalledRead.block} \u7b49\u5f85\u6821\u9a8c\uff0c\u4fdd\u6301\u64ad\u653e\u5668\u5e76\u81ea\u52a8\u91cd\u8bd5"
        pendingTorrentReadRetry?.let(feedbackHandler::removeCallbacks)
        val retry = Runnable {
            pendingTorrentReadRetry = null
            if (player !== media || isFinishing || isDestroyed || !requested) return@Runnable
            runCatching {
                media.seekTo(savedPosition)
                media.prepare()
                media.playWhenReady = autoPlay
            }.onFailure { error ->
                if (player === media) {
                    playerMessage = "\u6b64\u5206\u7247\u8bfb\u53d6\u6682\u65f6\u65e0\u6cd5\u6062\u590d\uff1a${error.localizedMessage.orEmpty()}"
                }
            }
        }
        pendingTorrentReadRetry = retry
        feedbackHandler.postDelayed(retry, 1_000L)
    }
    private fun showEmbeddedControls() {
        if (floating) return
        controlsVisible = true
        controlsHide?.let(feedbackHandler::removeCallbacks)
        controlsHide = null
        if (PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen, floating)) {
            val hide = Runnable {
                controlsHide = null
                if (PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen, floating)) {
                    controlsVisible = false
                }
            }
            controlsHide = hide
            feedbackHandler.postDelayed(hide, PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS)
        }
    }
    /** 全屏纵向滑动手势使用：读取媒体音量，归一化到 0..1。 */
    private fun readVolumeFraction(): Float {
        return player?.volume ?: appPlaybackVolume
    }
    /** 全屏纵向滑动手势使用：把 0..1 的目标音量写回媒体音量。 */
    private fun applyVolumeFraction(level: Float) {
        appPlaybackVolume = level.coerceIn(0f, 1f)
        player?.volume = appPlaybackVolume
    }
    private fun seekWithPriority(active: Player, targetMs: Long) {
        val before = active.currentPosition
        PlaybackCommands.seekTo(active, targetMs)
        lastEmbeddedControl = "seek:$before->$targetMs"
        val duration = maxOf(active.duration.coerceAtLeast(0L), stableDurationMs)
        task?.let { TorrentTasks.prioritizeSeek(it, targetMs, duration) }
        showEmbeddedControls()
    }
    private fun seekWithoutPlayer(targetMs: Long, durationMs: Long) {
        val target = targetMs.coerceAtLeast(0L)
        savedPosition = if (durationMs > 0L) target.coerceAtMost(durationMs) else target
        task?.let { TorrentTasks.prioritizeSeek(it, savedPosition, durationMs) }
        showEmbeddedControls()
    }
    @Composable
    private fun VideoSurface(modifier: Modifier, onQuality: () -> Unit = {}, onFiles: () -> Unit) {
        val currentTask = task
        val activeFile = currentTask?.files?.firstOrNull { it.index == currentTask.playingIndex }
        val link = if (currentTask != null && activeFile != null) StoredVideos.fileSource(currentTask, activeFile)
            else currentTask?.source.orEmpty()
        val known = if (currentTask != null && activeFile != null) mediaFactsFor(link, currentTask, activeFile) else 0L to 0
        if (link != stableDurationKey) { stableDurationKey = link; stableDurationMs = 0L }
        val rawDuration = player?.duration?.takeIf { it > 0 } ?: known.first
        if (rawDuration > stableDurationMs) stableDurationMs = rawDuration
        val mediaDuration = stableDurationMs
        val mediaHeight = player?.videoSize?.height?.takeIf { it > 0 } ?: known.second
        val coverage = when {
            currentTask == null || activeFile == null -> emptyList()
            currentTask.complete && StoredVideos.verifiedLocalFile(currentTask, activeFile) != null -> listOf(CacheRange(0L, activeFile.size))
            else -> TorrentTasks.verifiedRanges(currentTask, activeFile)
        }
        val resourceInfo = if (activeFile != null && currentTask != null) {
            val readState = currentTask.readState
            val downloadedPercent = (activeFile.done.toDouble() * 100 / activeFile.size.coerceAtLeast(1)).coerceIn(0.0, 100.0)
            val prefixPercent = (CacheCoverage.contiguousPrefixBytes(coverage).toDouble() * 100 /
                activeFile.size.coerceAtLeast(1)).coerceIn(0.0, 100.0)
            val transferInProgress = PlayerControlsLayoutPolicy.showConnectedPeers(
                currentTask.download, currentTask.paused, currentTask.queued,
                currentTask.complete, currentTask.cancelled
            )
            buildList {
                add("\u4efb\u52a1\u7d2f\u8ba1\u63a5\u6536\u6709\u6548\u8f7d\u8377 ${bytes(currentTask.payloadBytes)}")
                add("\u76ee\u6807\u6587\u4ef6\u8fdb\u5ea6 ${"%.1f".format(downloadedPercent)}%")
                add("\u5b8c\u6574 piece \u8fde\u7eed\u533a\u95f4 ${"%.1f".format(prefixPercent)}%")
                if (readState != null && player?.playbackState == Player.STATE_BUFFERING) {
                    val readAvailability = when (readState.stage) {
                        TorrentReadStage.SAFE_TO_READ -> "\u5f53\u524d block \u5df2\u5b89\u5168\u53ef\u8bfb"
                        TorrentReadStage.WAITING_FOR_DISK -> "block \u5df2\u5b8c\u6210\uff0c\u7b49\u5f85\u78c1\u76d8\u5199\u5165\u53ef\u89c1"
                        TorrentReadStage.WAITING_FOR_BLOCK -> "${readState.peersWithPiece} \u4e2a\u5df2\u8fde\u63a5\u8282\u70b9\u58f0\u660e\u6301\u6709\u6b64 piece\uff0c\u7b49\u5f85 block \u4e0b\u8f7d\u4e0e\u6821\u9a8c"
                        TorrentReadStage.WAITING_FOR_SOURCE -> "\u5f53\u524d\u8fde\u63a5\u8282\u70b9\u65e0\u6b64 piece\uff0c\u6b63\u5728\u9000\u907f\u91cd\u8bd5\u5e76\u91cd\u65b0\u53d1\u73b0\u8282\u70b9"
                        TorrentReadStage.SOURCE_UNKNOWN -> "\u76ee\u6807 piece \u7684\u8282\u70b9\u53ef\u7528\u6027\u672a\u77e5\uff0c\u6b63\u5728\u66f4\u65b0\u72b6\u6001"
                    }
                    add("\u5f53\u524d\u8bfb\u53d6 piece ${readState.piece} / block ${readState.block} @ ${bytes(readState.fileOffset)}\uff1a$readAvailability")
                    val recentOffsets = currentTask.readTrace.takeLast(4)
                    if (recentOffsets.size > 1) add("\u89e3\u590d\u7528\u5668\u5b9e\u9645\u8bfb\u53d6\u504f\u79fb ${recentOffsets.joinToString(" \u2192 ") { bytes(it.fileOffset) }}")
                }
                add(if (mediaDuration > 0) historyTime(mediaDuration) else "\u65f6\u957f\u8bfb\u53d6\u4e2d")
                add(if (mediaHeight > 0) "${mediaHeight}P" else "\u5206\u8fa8\u7387\u8bfb\u53d6\u4e2d")
                add(bytes(activeFile.size))
                add("\u4e0b\u8f7d ${bytes(currentTask.payloadRate.toLong())}/s")
                if (transferInProgress) add("\u8fde\u63a5\u8282\u70b9 ${currentTask.peers}")
            }.joinToString("  \u00b7  ")
        } else ""
        val coverageDescription = CacheCoverage.describe(coverage, activeFile?.size ?: 0L, mediaDuration)
        val overlayTitle = activeFile?.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: currentTask?.title.orEmpty().ifBlank { "资源解析" }
        val active = player
        val playerActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            PlayerControlButton({ showEmbeddedControls(); onQuality() }, Icons.Default.HighQuality, "画质选择", Modifier.weight(1f))
            PlayerControlButton({ showEmbeddedControls(); showTrackMenu() }, Icons.Default.Subtitles, "音轨与字幕", Modifier.weight(1f))
        }
        val taskControls: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            PlayerControlButton({ showEmbeddedControls(); onFiles() }, Icons.Default.PlaylistPlay, "切换视频", Modifier.weight(1f))
            PlayerControlButton({ showEmbeddedControls(); toggleFavorite() },
                if (isFavoriteLink(link)) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                if (isFavoriteLink(link)) "取消收藏" else "收藏视频", Modifier.weight(1f),
                if (isFavoriteLink(link)) Color(0xFFE53935) else Color.White)
        }

        androidx.compose.foundation.layout.BoxWithConstraints(modifier.background(Color.Black)) {
            val embeddedControlsHeight = PlayerControlsLayoutPolicy.embeddedHeight()
            val videoSurfaceHeight = if (fullscreen || floating) maxHeight else
                (maxHeight - embeddedControlsHeight).coerceAtLeast(120.dp)
            val isFullscreenOverlay = fullscreen || floating
            // Keep one surface attached while the player is created, retried, or
            // swapped between Media3 and VLC. movableVideoSurface also preserves
            // this AndroidView when its parent moves between inline and fullscreen.
            AndroidView(factory = { context ->
                (android.view.LayoutInflater.from(context).inflate(R.layout.player_surface, null, false) as PlayerView).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setErrorMessageProvider(null)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    useController = false
                    this.player = active
                }
            }, update = { view ->
                if (view.player !== active) view.player = active
                view.findViewById<View>(androidx.media3.ui.R.id.exo_shutter)?.visibility =
                    if (active is VlcTorrentPlayer) View.GONE else View.VISIBLE
            }, onRelease = { view -> view.player = null },
                modifier = Modifier.fillMaxWidth().height(videoSurfaceHeight).align(Alignment.TopCenter))
            if (active == null) {
                if (!floating) {
                    Box(Modifier.align(Alignment.Center).padding(20.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (requested && currentTask?.cancelled != true) CircularProgressIndicator(color = Color.White)
                            Text(
                                concisePlayerMessage(playerMessage.ifBlank {
                                    waitingPlaybackMessage(currentTask, activeFile, currentTask?.renderedFrameAt?.let { it > 0L } == true)
                                }),
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                    PlayerControlsOverlay(
                        player = null,
                        title = overlayTitle,
                        visible = !fullscreen || controlsVisible,
                        fullscreen = fullscreen,
                        positionHintMs = savedPosition,
                        durationHintMs = mediaDuration,
                        onToggleFullscreen = { changeFullscreen(!fullscreen) },
                        onPrev = { playPreviousStored() },
                        onNext = { playNextStored() },
                        onPlayPause = { requestPlayback(true); showEmbeddedControls() },
                        onSeekBackward = { seekWithoutPlayer(FullscreenPlaybackPolicy.rewindTarget(savedPosition), mediaDuration) },
                        onSeekForward = { seekWithoutPlayer(FullscreenPlaybackPolicy.forwardTarget(savedPosition, mediaDuration), mediaDuration) },
                        onSeekTo = { seekWithoutPlayer(it, mediaDuration) },
                        onUserInteraction = { showEmbeddedControls() },
                        speed = speed,
                        onSpeedSelected = { speed = it },
                        infoText = resourceInfo,
                        showBufferedProgress = false,
                        infoTextStyle = MaterialTheme.typography.labelSmall.copy(
                            fontSize = (13f * DisplaySettings.scale(this@PlayerActivity)).sp
                        ),
                        actionContent = playerActions,
                        controlsContent = taskControls,
                        timelineOverlay = {
                            AndroidView(factory = { context -> CacheCoverageView(context) }, update = { view ->
                                view.submit(coverage, activeFile?.size ?: 0L, coverageDescription)
                            }, modifier = Modifier.fillMaxSize())
                        },
                        modifier = if (isFullscreenOverlay) Modifier.fillMaxSize().align(Alignment.BottomCenter)
                            else Modifier.fillMaxWidth().height(embeddedControlsHeight).align(Alignment.BottomCenter)
                    )
                }
            } else {
                PlayerGestureLayer(
                    player = active,
                    modifier = Modifier.fillMaxSize(),
                    enabled = !floating,
                    onInteraction = { showEmbeddedControls() },
                    onTogglePlay = {
                        requestPlayback(active.playWhenReady != true)
                        showEmbeddedControls()
                    },
                    onSeekTo = { seekWithPriority(active, it) },
                    onVolumeChange = ::applyVolumeFraction,
                    volumeProvider = ::readVolumeFraction
                ) {
                    if (active.playWhenReady && active.playbackState == Player.STATE_BUFFERING) {
                        val message = playerMessage.ifBlank {
                            waitingPlaybackMessage(currentTask, activeFile, currentTask?.renderedFrameAt?.let { it > 0L } == true)
                        }
                        Box(Modifier.align(Alignment.Center).padding(12.dp).background(Color(0xB3000000)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text(concisePlayerMessage(message), color = Color.White, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                    PlayerControlsOverlay(
                        player = active,
                        title = overlayTitle,
                        visible = !floating && (!fullscreen || controlsVisible),
                        fullscreen = fullscreen,
                        // Fall back to the monotonic UI duration so a transient
                        // player.duration == 0 (buffering / unparsed moov) cannot
                        // collapse the timeline to 00:00 while streaming.
                        durationHintMs = mediaDuration,
                        onToggleFullscreen = { changeFullscreen(!fullscreen) },
                        onPrev = { playPreviousStored() },
                        onNext = { playNextStored() },
                        onPlayPause = { requestPlayback(active.playWhenReady != true); showEmbeddedControls() },
                        onSeekBackward = { seekWithPriority(active, FullscreenPlaybackPolicy.rewindTarget(active.currentPosition)) },
                        onSeekForward = { seekWithPriority(active, FullscreenPlaybackPolicy.forwardTarget(active.currentPosition, active.duration.coerceAtLeast(0L))) },
                        onSeekTo = { seekWithPriority(active, it) },
                        onUserInteraction = { showEmbeddedControls() },
                        speed = speed,
                        onSpeedSelected = { value -> speed = value; PlaybackCommands.setSpeed(active, value) },
                        infoText = resourceInfo,
                        showBufferedProgress = false,
                        infoTextStyle = MaterialTheme.typography.labelSmall.copy(
                            fontSize = (13f * DisplaySettings.scale(this@PlayerActivity)).sp
                        ),
                        actionContent = playerActions,
                        controlsContent = taskControls,
                        timelineOverlay = {
                            AndroidView(factory = { context -> CacheCoverageView(context) }, update = { view ->
                                view.submit(coverage, activeFile?.size ?: 0L, coverageDescription)
                            }, modifier = Modifier.fillMaxSize())
                        },
                        modifier = if (isFullscreenOverlay) {
                            Modifier.fillMaxSize().align(Alignment.BottomCenter)
                        } else {
                            Modifier.fillMaxWidth().height(embeddedControlsHeight).align(Alignment.BottomCenter)
                        }
                    )
                }
            }
        }
    }
    private fun formatTime(value: Long): String {
        val seconds = (value.coerceAtLeast(0) / 1000)
        return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%02d:%02d".format(seconds / 60, seconds % 60)
    }
    private fun showTrackMenu() {
        val vlc = player as? VlcTorrentPlayer
        if (vlc != null) {
            android.app.AlertDialog.Builder(this).setTitle("音轨与字幕")
                .setItems(arrayOf("选择音轨", "选择字幕")) { _, which ->
                    showVlcTrackPicker(vlc, subtitle = which == 1)
                }.show()
            return
        }
        val exo = player as? ExoPlayer
        if (exo == null) {
            android.widget.Toast.makeText(this, "当前播放内核暂不支持轨道选择", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        android.app.AlertDialog.Builder(this).setTitle("音轨与字幕")
            .setItems(arrayOf("选择音轨", "选择字幕")) { _, which ->
                showTrackPicker(exo, if (which == 0) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT)
            }.show()
    }
    private fun showVlcTrackPicker(vlc: VlcTorrentPlayer, subtitle: Boolean) {
        val tracks = if (subtitle) vlc.subtitleTrackChoices() else vlc.audioTrackChoices()
        if (tracks.isEmpty()) {
            android.widget.Toast.makeText(this, if (subtitle) "此视频没有可选的内嵌字幕轨道" else "此视频没有可选的音轨", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val labels = buildList {
            add(if (subtitle) "关闭字幕" else "自动选择")
            tracks.forEach { track -> add("${if (track.selected) "✓ " else ""}${track.label}") }
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(if (subtitle) "字幕轨道" else "音轨")
            .setItems(labels.toTypedArray()) { _, index ->
                if (subtitle) {
                    if (index == 0) {
                        vlc.selectSubtitleTrack(-1)
                        TrackPreferenceStore.save(this, task?.id.orEmpty(), task?.playingIndex ?: -1, C.TRACK_TYPE_TEXT, "", -1, "off")
                    } else {
                        val choice = tracks[index - 1]
                        vlc.selectSubtitleTrack(choice.id)
                        TrackPreferenceStore.save(this, task?.id.orEmpty(), task?.playingIndex ?: -1, C.TRACK_TYPE_TEXT,
                            TrackPreferenceStore.signature(choice.label), index - 1)
                    }
                } else if (index == 0) {
                    vlc.selectAutomaticAudioTrack()
                    TrackPreferenceStore.save(this, task?.id.orEmpty(), task?.playingIndex ?: -1, C.TRACK_TYPE_AUDIO, "", -1, "auto")
                } else {
                    val choice = tracks[index - 1]
                    vlc.selectAudioTrack(choice.id)
                    TrackPreferenceStore.save(this, task?.id.orEmpty(), task?.playingIndex ?: -1, C.TRACK_TYPE_AUDIO,
                        TrackPreferenceStore.signature(choice.label), index - 1)
                }
            }.show()
    }
    private fun showTrackPicker(exo: ExoPlayer, type: Int) {
        val choices = mutableListOf<Pair<androidx.media3.common.Tracks.Group, Int>>()
        val labels = mutableListOf(if (type == C.TRACK_TYPE_TEXT) "关闭字幕" else "自动选择")
        exo.currentTracks.groups.filter { it.type == type }.forEach { group ->
            for (i in 0 until group.length) if (group.isTrackSupported(i)) {
                val format = group.getTrackFormat(i)
                val label = format.label?.takeIf(String::isNotBlank) ?: format.language?.takeIf(String::isNotBlank) ?: "轨道 ${choices.size + 1}"
                choices += group to i
                labels += label
            }
        }
        android.app.AlertDialog.Builder(this).setTitle(if (type == C.TRACK_TYPE_TEXT) "字幕轨道" else "音轨")
            .setItems(labels.toTypedArray()) { _, index ->
                val builder = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
                val currentTask = task
                val fileIndex = currentTask?.playingIndex ?: -1
                if (index == 0) {
                    val isSubtitle = type == C.TRACK_TYPE_TEXT
                    builder.setTrackTypeDisabled(type, isSubtitle)
                    TrackPreferenceStore.save(this, currentTask?.id.orEmpty(), fileIndex, type, "", -1, if (isSubtitle) "off" else "auto")
                }
                else {
                    builder.setTrackTypeDisabled(type, false)
                    val (group, track) = choices[index - 1]
                    builder.addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(track)))
                    TrackPreferenceStore.save(this, currentTask?.id.orEmpty(), fileIndex, type,
                        TrackPreferenceStore.signature(group.getTrackFormat(track)), index - 1)
                }
                exo.trackSelectionParameters = builder.build()
            }.show()
    }
    /** Restore a saved track only after this media item exposes its selectable tracks. */
    private fun restoreTrackPreference(exo: ExoPlayer, task: TorrentTask, file: TaskFile, type: Int): Boolean {
        val preference = TrackPreferenceStore.read(this, task.id, file.index, type) ?: return true
        val isSubtitle = type == C.TRACK_TYPE_TEXT
        val builder = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
        if (preference.mode == "off" || preference.mode == "auto") {
            builder.setTrackTypeDisabled(type, isSubtitle && preference.mode == "off")
            exo.trackSelectionParameters = builder.build()
            return true
        }
        val tracks = exo.currentTracks.groups.filter { it.type == type }
            .flatMap { group -> (0 until group.length).filter { group.isTrackSupported(it) }.map { index ->
                Triple(group, index, TrackPreferenceStore.signature(group.getTrackFormat(index)))
            } }
        if (tracks.isEmpty()) return false
        val selectedIndex = TrackPreferenceStore.resolveIndex(preference, tracks.map { it.third })
        val chosen = tracks.getOrNull(selectedIndex) ?: return false
        builder.setTrackTypeDisabled(type, false)
            .addOverride(TrackSelectionOverride(chosen.first.mediaTrackGroup, listOf(chosen.second)))
        exo.trackSelectionParameters = builder.build()
        return true
    }
    private fun preserveSelectedAudioTrack(media: Player, task: TorrentTask, file: TaskFile) {
        if (media is ExoPlayer) {
            val audioGroups = media.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            var audioIndex = 0
            for (group in audioGroups) {
                for (trackIndex in 0 until group.length) {
                    if (!group.isTrackSupported(trackIndex)) continue
                    if (group.isTrackSelected(trackIndex)) {
                        TrackPreferenceStore.save(this, task.id, file.index, C.TRACK_TYPE_AUDIO,
                            TrackPreferenceStore.signature(group.getTrackFormat(trackIndex)), audioIndex)
                        return
                    }
                    audioIndex++
                }
            }
        } else if (media is VlcTorrentPlayer) {
            val tracks = media.audioTrackChoices()
            val selectedIndex = tracks.indexOfFirst { it.selected }
            if (selectedIndex >= 0) {
                TrackPreferenceStore.save(this, task.id, file.index, C.TRACK_TYPE_AUDIO,
                    TrackPreferenceStore.signature(tracks[selectedIndex].label), selectedIndex)
            }
        }
    }

    private fun waitingPlaybackMessage(target: TorrentTask?, file: TaskFile?, renderedFrame: Boolean): String {
        if (target == null) return "\u6b63\u5728\u8fde\u63a5\u8d44\u6e90"
        if (!MagnetPlayerMessagePolicy.shouldShowWaitingState(target.playbackFromLocalFile)) return ""
        target.unplayableReason.takeIf(String::isNotBlank)?.let { return concisePlayerMessage(it) }
        val state = when {
            target.cancelled -> "\u4efb\u52a1\u5df2\u53d6\u6d88"
            target.paused -> "\u4efb\u52a1\u5df2\u6682\u505c"
            target.queued -> "\u7b49\u5f85\u4e0b\u8f7d"
            target.peers == 0 && !target.complete -> "\u7b49\u5f85\u8d44\u6e90\u8282\u70b9"
            else -> if (renderedFrame) "\u64ad\u653e\u7f13\u51b2" else "\u6b63\u5728\u52a0\u8f7d\u89c6\u9891"
        }
        val progress = file?.takeIf { it.size > 0L && it.done > 0L }?.let {
            val percent = (it.done.toDouble() * 100.0 / it.size.coerceAtLeast(1L)).coerceIn(0.0, 100.0)
            "\u5df2\u4e0b\u8f7d ${"%.0f".format(percent)}%"
        }
        return listOfNotNull(state, progress).joinToString(" \u00b7 ")
    }

    private fun concisePlayerMessage(message: String): String {
        return MagnetPlayerMessagePolicy.concise(message)
    }

    private fun mediaFactsFor(source: String, task: TorrentTask, file: TaskFile): Pair<Long, Int> {
        if (durationCacheKey != source) {
            durationCacheKey = source
            cachedMediaFacts = MediaFacts.read(this, source)
            cachedHistoryDuration = LibraryStore.playbackDuration(this, task.id, file.index)
        }
        return cachedMediaFacts.first.takeIf { it > 0 }?.let { it to cachedMediaFacts.second }
            ?: (cachedHistoryDuration to cachedMediaFacts.second)
    }
    override fun onStart() {
        super.onStart()
        task?.let { if (!attached) { it.viewers++; attached = true }; TorrentTasks.schedule() }
    }
    override fun onStop() {
        if (Build.VERSION.SDK_INT >= 26 && (pipRequested || floating || isInPictureInPictureMode)) { super.onStop(); return }
        startupUrgeJob?.cancel()
        startupUrgeJob = null
        releasePlayer()
        task?.let { if (attached) { it.viewers = (it.viewers - 1).coerceAtLeast(0); attached = false } }
        super.onStop()
    }
    override fun onDestroy() {
        controlsHide?.let(feedbackHandler::removeCallbacks)
        controlsHide = null
        releasePlayer(); task?.let {
            if (attached) { it.viewers = (it.viewers - 1).coerceAtLeast(0); attached = false }
            it.lastUsed = System.currentTimeMillis()
            if (!isChangingConfigurations && !superseded && !it.download) {
                if (autoCacheRetained || it.retainedCache) TorrentTasks.pause(it)
                else TorrentTasks.cancel(it, delete = true)
            }
        }
        TorrentTasks.persist()
        if (activePlayer.get() === this) activePlayer.clear()
        super.onDestroy()
    }

    private fun invalidatePendingAudioProbe() {
        playbackStartGeneration++
        pendingAudioProbeKey = null
        pendingAudioProbeJob?.cancel()
        pendingAudioProbeJob = null
    }

    private fun bytes(value: Long): String = when {
        value >= 1024 * 1024 * 1024 -> "%.1f GB".format(value / (1024.0 * 1024 * 1024))
        value >= 1024 * 1024 -> "%.1f MB".format(value / (1024.0 * 1024))
        value >= 1024 -> "%.1f KB".format(value / 1024.0)
        else -> "$value B"
    }
}
