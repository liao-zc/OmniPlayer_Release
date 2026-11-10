package com.omniplayer.magnet

import com.omniplayer.magnet.model.*
import com.omniplayer.core.*
import com.omniplayer.magnet.player.FullscreenControlsPolicy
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class PlayerActivity : ComponentActivity() {
    private var player by mutableStateOf<Player?>(null)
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
    private var retryAfter = 0L
    private var task: TorrentTask? = null
    private var activeView: PlayerView? = null
    private var activeOverlay: View? = null
    private var scrubbing = false
    private var lastEmbeddedControl = "none"
    private val feedbackHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var feedbackHide: Runnable? = null
    private var controlsHide: Runnable? = null
    private var resumeAfterScrub = false
    private var attached = false
    private var superseded = false
    private var lastHistoryAt=0L
    private var qualityHeight = 0
    private var durationCacheKey = ""
    private var cachedMediaFacts = 0L to 0
    private var cachedHistoryDuration = 0L
    private val verifiedLocalRetryAttempts = mutableSetOf<String>()
    private var aviHeaderProbeKey = ""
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
        savedPosition = savedInstanceState?.getLong("position") ?: task?.let { LibraryStore.playbackPosition(this, it.id, requestedFileIndex) } ?: 0L
        speed = savedInstanceState?.getFloat("speed") ?: 1f
        fullscreen = savedInstanceState?.getBoolean("fullscreen") ?: false
        updateSystemBars()
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79), background = Color(0xFFF3F8FA))) {
                val current = task
                val configuration = LocalConfiguration.current
                val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                val inlineVideoHeight = if (landscape) {
                    minOf(configuration.screenHeightDp * 0.58f, configuration.screenWidthDp * 9f / 16f).coerceAtLeast(160f).dp
                } else (configuration.screenWidthDp * 9f / 16f).coerceAtLeast(180f).dp
                var playbackUiTick by remember(current) { mutableIntStateOf(0) }
                LaunchedEffect(current) { while (true) { playbackUiTick++; delay(500) } }
                val activeFile = remember(current, playbackUiTick) { current?.files?.firstOrNull { it.index == current.playingIndex } }
                var favorite by remember { mutableStateOf(LibraryStore.readFavorites(this).any { it.source == source }) }
                var torrentFavorite by remember(current) { mutableStateOf(current?.let { LibraryStore.isTorrentFavorite(this, it.source) } == true) }
                var showTorrentFavoriteDialog by remember { mutableStateOf(false) }
                var torrentFavoriteName by remember(current) { mutableStateOf(current?.title.orEmpty()) }
                var fileDialog by remember { mutableStateOf(false) }
                var qualityDialog by remember { mutableStateOf(false) }
                var deleteDialog by remember { mutableStateOf(false) }
                var deleteFromToggle by remember { mutableStateOf(false) }
                var networkDialog by remember { mutableStateOf(false) }
                BackHandler(enabled = fullscreen && !floating) { changeFullscreen(false) }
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
                                val torrentReadyForStream = !current.cancelled && !current.paused && !current.queued && !current.moving && current.destination == null
                                val isAvi = requestedVideo?.path?.substringAfterLast('.', "")?.lowercase() in setOf("avi", "divx")
                                val firstStreamPieceVerified = isAvi && synchronized(current.nativeLock) {
                                    current.handle?.takeIf { it.isValid }?.let { handle ->
                                        current.streamRangeStart >= 0 && handle.havePiece(current.streamRangeStart)
                                    } == true
                                }
                                val waitForAviFirstPiece = isAvi && !CachePlaybackPolicy.canStartAviStream(
                                    metadataAvailable = current.files.isNotEmpty(),
                                    firstPieceVerified = firstStreamPieceVerified,
                                    completeLocalCopyExists = completeLocalFile?.index == requestedVideo?.index
                                )
                                if (attached && requested && requestedVideo != null && !current.streaming && completeLocalFile == null) {
                                    // Start streaming AVI as soon as its first startup piece is verified.
                                    TorrentTasks.playFile(current, requestedVideo.index)
                                }
                                if (waitForAviFirstPiece && player == null) {
                                    playerMessage = "AVI 正在等待首个有效分片；校验完成后立即开始播放"
                                } else if (playerMessage.startsWith("AVI 正在等待首个有效分片")) {
                                    playerMessage = ""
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
                                if (attached && requested && player == null && !waitForAviFirstPiece && (completeLocalFile != null || torrentReadyForStream) && current.files.isNotEmpty() && System.currentTimeMillis() > retryAfter) {
                                    val file = completeLocalFile ?: current.files.firstOrNull { it.index == current.playingIndex && it.video && it.index !in current.deletedFiles }
                                        ?: current.files.filter { it.video && it.index !in current.deletedFiles }.sortedWith(compareByDescending<TaskFile> { it.index in current.selected }.thenByDescending { it.done >= it.size }.thenByDescending { it.size }).firstOrNull()
                                    if (file != null) {
                                        if (savedPosition <= 0L) savedPosition = LibraryStore.playbackPosition(this@PlayerActivity, current.id, file.index)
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
                                        .put("aviWaitForFirstPiece", waitForAviFirstPiece).put("aviFirstPieceVerified", firstStreamPieceVerified)
                                        .put("payloadRate", current.payloadRate).put("payloadBytes", current.payloadBytes)
                                        .put("rate", current.rate).put("dhtNodes", current.dhtNodes).put("seeds", current.seeds)
                                        .put("downloadLimit", current.downloadLimit).put("uploadLimit", current.uploadLimit)
                                        .put("outgoingUtp", current.outgoingUtp).put("fullscreen", fullscreen).put("floating", floating).put("transportFallbackUsed", current.transportFallbackUsed).put("metadataReplacements", current.engine?.metadataReplacements ?: 0).put("restoredTrackers", current.engine?.restoredTrackers ?: 0).put("networkMessage", current.networkMessage)
                                        .put("streaming", current.streaming).put("playbackFromLocalFile", current.playbackFromLocalFile).put("sequentialStartupActive", current.sequentialStartupActive).put("streamRangeStart", current.streamRangeStart).put("streamRangeEnd", current.streamRangeEnd).put("lastSeekPositionMs", current.lastSeekPositionMs).put("lastSeekPiece", current.lastSeekPiece).put("startupPieces", startupPieces).put("cacheFlushGeneration", current.engine?.cacheFlushGeneration ?: -1L)
                                        .put("controllerEnabled", activeOverlay?.visibility == View.VISIBLE).put("controllerFullyVisible", activeOverlay?.isShown == true).put("controllerRootVisibility", activeOverlay?.visibility ?: -1).put("qualityViewVisibility", activeOverlay?.findViewById<View>(R.id.player_quality)?.visibility ?: -1).put("lastEmbeddedControl", lastEmbeddedControl).put("playerClass", player?.javaClass?.simpleName.orEmpty()).put("playerDebug", (player as? VlcTorrentPlayer)?.debugInfo() ?: lastVlcDebug)
                                        .put("videoHeight", player?.videoSize?.height ?: 0).put("qualityHeight", qualityHeight).put("storedQueue", JSONArray().also { a -> StoredVideos.queue(current).forEach { row -> a.put(JSONObject().put("task", row.first.id).put("index", row.second.index).put("done", row.second.done).put("size", row.second.size)) } }).put("queued", current.queued).put("cancelled", current.cancelled).put("currentFile", current.playingIndex).toString())
                                    val tasks = JSONArray()
                                    TorrentTasks.tasks.values.forEach { tasks.put(JSONObject().put("id", it.id).put("done", it.done).put("total", it.total).put("paused", it.paused).put("queued", it.queued).put("cancelled", it.cancelled).put("folder", it.folder.absolutePath)) }
                                    File(filesDir, "tasks-check.json").writeText(tasks.toString())
                                }.onFailure { android.util.Log.w("OmniPlayer", "Unable to update debug state", it) } }
                                refreshProgress()
                                delay(500)
                            }
                        }
                }
                if (fullscreen || floating) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        VideoSurface(Modifier.fillMaxSize(), onQuality = { qualityDialog = true }, onFiles = { fileDialog = true })
                        if ((player == null || current?.renderedFrameAt == 0L) && !floating) Column(Modifier.align(Alignment.Center).padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (requested) CircularProgressIndicator(color = Color.White)
                            else TextButton(onClick = { requestPlayback(true) }) { Text("重试播放", color = Color.White) }
                            Text(current?.unplayableReason.orEmpty().ifBlank { playerMessage.ifBlank { "正在等待首个可读分片…" } }, color = if (current?.unplayableReason.orEmpty().isNotBlank()) Color(0xFFFF8A80) else Color.White)
                            activeFile?.let { file ->
                                val knownFacts = mediaFactsFor(StoredVideos.fileSource(current!!, file), current, file)
                                val duration = player?.duration?.takeIf { it > 0 } ?: knownFacts.first
                                val height = player?.videoSize?.height?.takeIf { it > 0 } ?: knownFacts.second
                                val fraction = (file.done.toDouble() * 100.0 / file.size.coerceAtLeast(1)).coerceIn(0.0, 100.0)
                                Text(file.path.substringAfterLast('/'), color = Color.White, maxLines = 1)
                                Text("${if (duration > 0) historyTime(duration) else "时长读取中"} · ${if (height > 0) "${height}P" else "分辨率读取中"} · ${bytes(file.size)} · ${"%.1f".format(fraction)}% · 下载 ${bytes(current?.payloadRate?.toLong() ?: 0L)}/秒", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                } else {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回上一级") }
                        Text(title, modifier = Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { startActivity(Intent().setClassName(packageName, "com.omniplayer.settings.SettingsActivity").putExtra("section", "magnet")) }) {
                            Icon(Icons.Default.Settings, "设置", tint = Color.Black)
                        }
                    }
                    val compact = LocalConfiguration.current.screenHeightDp < 720
                    val bodyScroll = rememberScrollState()
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(bodyScroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current == null) {
                        Text("任务启动失败：${result.exceptionOrNull()?.localizedMessage}")
                    } else {
                        if (player != null) {
                            VideoSurface(Modifier.fillMaxWidth().height(inlineVideoHeight), onQuality = { qualityDialog = true }, onFiles = { fileDialog = true })
                        } else {
                            Card(Modifier.fillMaxWidth().height(240.dp)) { Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (current.cancelled) "任务已取消" else if (requested) "正在等待首个可读分片…" else "选择视频后播放或下载")
                                Text(playerMessage, style = MaterialTheme.typography.bodySmall)
                            } }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = {
                                when {
                                    TorrentTasks.isDownloading(current) -> TorrentTasks.stopDownload(current)
                                    current.download && (current.paused || current.queued) -> TorrentTasks.resume(current)
                                    current.selected.isEmpty() -> playerMessage = "\u8bf7\u81f3\u5c11\u9009\u62e9\u4e00\u4e2a\u8981\u4e0b\u8f7d\u7684\u6587\u4ef6"
                                    else -> { releasePlayer(); TorrentTasks.download(current) }
                                }
                            }, enabled = !current.moving && !current.stopping && !current.clearing) {
                                Icon(Icons.Default.Download, if (TorrentTasks.isDownloading(current)) "\u505c\u6b62\u4e0b\u8f7d" else "\u4e0b\u8f7d", tint = if (TorrentTasks.isDownloading(current)) Color(0xFFE53935) else Color(0xFF263238))
                            }
                            IconButton(onClick = { deleteFromToggle = false; deleteDialog = true }) { Icon(Icons.Default.Delete, "删除文件", tint = Color(0xFF263238)) }
                        }
                        activeFile?.let { file ->
                            val displayedDone = if (current.complete && file.index in current.selected) file.size else file.done
                            val fraction = (displayedDone.toFloat() / file.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(file.path.substringAfterLast('/'), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                val knownFacts = mediaFactsFor(StoredVideos.fileSource(current, file), current, file)
                                val duration = player?.duration?.takeIf { it > 0 } ?: knownFacts.first
                                val height = player?.videoSize?.height?.takeIf { it > 0 } ?: knownFacts.second
                            Text("${bytes(displayedDone)} / ${bytes(file.size)}（${"%.1f".format(fraction * 100)}%） · 下载 ${bytes(current.payloadRate.toLong())}/秒 · ${if (duration > 0) formatTime(duration) else "时长读取中"} · ${if (height > 0) "${height}P" else "分辨率读取中"}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF444444))
                                }
                            }
                        }
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFF0F3F5))) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(current.unplayableReason.ifBlank { current.status }, Modifier.weight(1f), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                if (current.files.isEmpty() || current.peers == 0 && !current.complete) {
                                    IconButton(onClick = { TorrentTasks.retryDiscovery(current) }) { Icon(Icons.Default.Refresh, "重新解析 / 连接") }
                                    IconButton(onClick = { networkDialog = true }) { Icon(Icons.Default.Wifi, "网络诊断") }
                                }
                            }
                        }
                        if (current.files.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("真实文件列表（${current.files.size} 项）", Modifier.weight(1f))
                                TextButton(onClick = {
                                    if (torrentFavorite) {
                                        LibraryStore.removeTorrentFavorite(this@PlayerActivity, current.source)
                                        torrentFavorite = false
                                    } else {
                                        torrentFavoriteName = current.title
                                        showTorrentFavoriteDialog = true
                                    }
                                }) { Text(if (torrentFavorite) "已收藏解析结果" else "收藏解析结果") }
                                TextButton(onClick = { fileDialog = true }) { Text("选择文件") }
                            }
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 120.dp)) {
                                items(current.files) { file ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = file.index in current.selected, onCheckedChange = { checked -> TorrentTasks.select(current, if (checked) current.selected + file.index else current.selected - file.index) })
                                        Column(Modifier.weight(1f)) {
                                            Text(file.path, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                                            Text("${bytes(file.done)} / ${bytes(file.size)}", style = MaterialTheme.typography.labelSmall)
                                        }
                                        IconButton(onClick = { copyFileMagnet(current, file) }) { Icon(Icons.Default.ContentCopy, "复制磁力：${file.path.substringAfterLast('/')}") }
                                        if (file.video) TextButton(onClick = { switchVideo(current, file.index) }) { Text("播放此文件") }
                                    }
                                }
                            }
                        }
                        Text("${if (current.cancelled) "任务已取消" else if (current.paused) "任务已暂停" else if (current.queued) "任务排队中" else if (current.complete) "文件已校验保存" else "后台任务持续运行"} · ${current.folder.absolutePath}", maxLines = 2, style = MaterialTheme.typography.labelSmall)
                        if (deleteDialog) AlertDialog(onDismissRequest = { deleteDialog = false; deleteFromToggle = false },
                            title = { Text(if (deleteFromToggle) "删除已完成文件？" else "清空当前任务文件？") },
                            text = { Text(if (deleteFromToggle) "该下载已完成。确认后会删除本机文件和任务记录，收藏记录会保留。" else "将停止任务并永久删除当前任务的下载文件。") },
                            confirmButton = { TextButton(onClick = { requested = false; releasePlayer(); TorrentTasks.cancel(current, true); deleteDialog = false; deleteFromToggle = false; finish() }) { Text(if (deleteFromToggle) "删除文件" else "确认清空") } },
                            dismissButton = { TextButton(onClick = { deleteDialog = false; deleteFromToggle = false }) { Text("取消") } })
                    }
                    }
                }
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
                        if (fileDialog) AlertDialog(onDismissRequest = { fileDialog = false }, title = { Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { fileDialog = false }) { Icon(Icons.Default.ArrowBack, "返回播放器") }
                            Text("选择下载 / 切换视频")
                        } }, text = {
                            Column {
                                Text("已下载的视频（含未完成）")
                                LazyColumn(Modifier.heightIn(max = 140.dp)) {
                                    items(StoredVideos.queue(current), key = { it.first.id + ":" + it.second.index }) { row ->
                                        TextButton(onClick = { openStored(row.first, row.second); fileDialog = false }) { Text(row.second.path.substringAfterLast('/')) }
                                    }
                                }
                                Text("当前链接文件")
                                Row { TextButton(onClick = { TorrentTasks.select(current, current.files.map { it.index }.toSet()) }) { Text("全选") }; TextButton(onClick = { TorrentTasks.select(current, emptySet()) }) { Text("全不选") } }
                                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                                    items(current.files.filter { it.index !in current.deletedFiles }) { file -> Column {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(file.index in current.selected, { checked -> TorrentTasks.select(current, if (checked) current.selected + file.index else current.selected - file.index) })
                                            Text(file.path, Modifier.weight(1f))
                                        }
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(file.path.substringAfterLast('/'), Modifier.weight(1f), maxLines = 1)
                                            IconButton(onClick = { copyFileMagnet(current, file) }) { Icon(Icons.Default.ContentCopy, "复制磁力：${file.path.substringAfterLast('/')}") }
                                            if (file.video) IconButton(onClick = { switchVideo(current, file.index); fileDialog = false }) { Icon(Icons.Default.PlayArrow, "切换播放：${file.path.substringAfterLast('/')}") }
                                        }
                                    } }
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
                    if (networkDialog) AlertDialog(onDismissRequest = { networkDialog = false }, title = { Text("真实网络诊断") }, text = {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("应用下载限速：${current.downloadLimit}（0 为不限速）\n应用上传限速：${current.uploadLimit}（0 为不限速）")
                            Text("有效载荷速度：${bytes(current.payloadRate.toLong())}/秒\n含协议总速度：${bytes(current.rate.toLong())}/秒")
                            Text("连接阶段：${current.discoveryStage}")
                            Text("资源节点：${current.peers}，其中种子：${current.seeds}\n连接数：${current.connectionCount}，DHT 节点：${current.dhtNodes}")
                            Text("有效接收：${bytes(current.payloadBytes)}\nTCP / uTP 自动选择：优先 TCP，无有效传输后自动尝试出站 uTP；DHT、Tracker、局域网发现已启用")
                            Text(if (current.peers == 0) "当前没有资源连接。DHT 为 0 时请对照切换 Wi-Fi / 移动网络，检查 VPN 和 UDP 可达性；DHT 正常仍无节点时可能是资源无人做种。"
                                else if (current.payloadRate < 1024) "已建立连接但没有足够有效数据；请用同一链接、同一网络与其他 BT 客户端对照。节点存在不代表节点愿意发送数据。"
                                else "正在接收有效数据。边下边播需要下载速度持续高于视频码率。")
                            if (current.networkMessage.isNotBlank()) Text("最近的 Tracker / 监听事件：${current.networkMessage}")
                            Text(playerMessage)
                        }
                    }, confirmButton = { TextButton(onClick = { networkDialog = false }) { Text("关闭") } })
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("play-requested", requested)
        outState.putBoolean("autoplay", autoPlay)
        outState.putLong("position", player?.currentPosition ?: savedPosition)
        outState.putFloat("speed", speed)
        outState.putBoolean("fullscreen", fullscreen)
        super.onSaveInstanceState(outState)
    }
    /** TC-043.4: restore embedded controls and the timeline after device rotation. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateSystemBars()
        window.decorView.postDelayed({
            showEmbeddedControls()
            refreshProgress()
        }, 120)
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
        releasePlayer(); savedPosition = LibraryStore.playbackPosition(this, task.id, index); retryAfter = 0
        val file = task.files.firstOrNull { it.index == index && it.video && it.index !in task.deletedFiles }
        if (file != null && StoredVideos.verifiedLocalFile(task, file) != null) {
            TorrentTasks.playLocalFile(task, index)
        } else {
            TorrentTasks.switchStreamFile(task, index)
        }
        requested = true; autoPlay = true
    }
    private fun startPlayback(task: TorrentTask, file: TaskFile, forceSoftware: Boolean = false) {
        task.playbackFailed = false
        val verifiedPath = StoredVideos.verifiedLocalFile(task, file)
        val localFile = verifiedPath ?: File(task.folder, file.path)
        val verifiedBytes = if (task.complete && file.index in task.selected) file.size else file.done
        val verifiedLocalFile = verifiedPath != null && CachePlaybackPolicy.useVerifiedLocalFile(file.size, verifiedBytes, true, localFile.length())
        // Media3's Matroska extractor may synchronously seek to end-of-file cues
        // before emitting the first frame. The verified-piece Media3 source is
        // sequential, so that tail read can hold startup until the whole MKV
        // arrives. Use LibVLC's range-aware stream for partial MKV playback;
        // complete local MKVs retain the regular Media3 hardware path.
        val streamingMkv = !verifiedLocalFile && MediaFormats.extension(file.path) == "mkv"
        val realMedia = forceSoftware || MediaFormats.useSoftware(file.path) || streamingMkv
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
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 60_000, 1_000, 3_000).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(
                if (verifiedLocalFile) DefaultDataSource.Factory(this)
                else DataSource.Factory { TorrentFileDataSource(
                    { task.handle }, { task.engine?.cacheFlushGeneration ?: -1L }, task.nativeLock, task.pieceAvailabilitySignal,
                    startupRangeEnd = { task.streamRangeEnd.takeIf { task.streaming && task.sequentialStartupActive } },
                    startupRangeStart = { task.streamRangeStart.takeIf { task.streaming && task.sequentialStartupActive } }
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
                    LibraryStore.addPlayback(this@PlayerActivity, file.path.substringAfterLast('/'), source, savedPosition, media.duration.coerceAtLeast(0))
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
                if (player === media && playedOnce && playbackState == Player.STATE_BUFFERING) task.rebufferCount++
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
                        playerMessage = error.message?.takeIf { it.isNotBlank() } ?: "播放失败：${error.errorCodeName}；可重试或查看网络诊断"
                        task.playbackFailed = true
                        if (!task.download) TorrentTasks.pause(task)
                        TorrentTasks.schedule()
                        retryAfter = System.currentTimeMillis() + 3000
                        releasePlayer()
                    }
                }
            }
        })
        player = media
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
        val hash = Regex("(?i)btih:([a-f0-9]{40})").find(link)?.groupValues?.get(1)?.lowercase()
        val fileIndex = f?.index
        val existing = LibraryStore.readFavorites(this).firstOrNull { entry ->
            val entryHash = Regex("(?i)btih:([a-f0-9]{40})").find(entry.source)?.groupValues?.get(1)?.lowercase()
            val entryIndex = Regex("(?i)[?&]so=(\\d+)(?:&|$)").find(entry.source)?.groupValues?.get(1)?.toIntOrNull()
            if (hash != null && fileIndex != null) entryHash == hash && entryIndex == fileIndex else entry.source == link
        }
        if(existing != null) LibraryStore.removeFavoriteBySource(this, existing.source)
        else LibraryStore.addFavorite(this,f?.path?.substringAfterLast('/') ?: t.title,link)
        refreshProgress()
    }
    private fun isFavoriteLink(link: String): Boolean {
        val hash = Regex("(?i)btih:([a-f0-9]{40})").find(link)?.groupValues?.get(1)?.lowercase()
        val index = Regex("(?i)[?&]so=(\\d+)(?:&|$)").find(link)?.groupValues?.get(1)?.toIntOrNull()
        return LibraryStore.readFavorites(this).any { entry ->
            if (hash != null && index != null) {
                val entryHash = Regex("(?i)btih:([a-f0-9]{40})").find(entry.source)?.groupValues?.get(1)?.lowercase()
                val entryIndex = Regex("(?i)[?&]so=(\\d+)(?:&|$)").find(entry.source)?.groupValues?.get(1)?.toIntOrNull()
                entryHash == hash && entryIndex == index
            } else entry.source == link
        }
    }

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
    private fun copyFileMagnet(current: TorrentTask, file: TaskFile) {
        val extras = current.source.substringAfter('?', "").split('&').filter {
            it.startsWith("tr=", true) || it.startsWith("x.pe=", true) || it.startsWith("ws=", true) || it.startsWith("xs=", true)
        }.distinct().joinToString("") { "&$it" }
        val link = "magnet:?xt=urn:btih:${current.id}&dn=${java.net.URLEncoder.encode(file.path.substringAfterLast('/'), "UTF-8")}&so=${file.index}$extras"
        val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(file.path.substringAfterLast('/'), link))
        android.widget.Toast.makeText(this, "已复制磁力链接（包含文件选择，需接收方支持）", android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun cycleSpeed() {
        val values = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        speed = values[(values.indexOf(speed) + 1) % values.size]
        player?.let { com.omniplayer.core.media.PlaybackCommands.setSpeed(it, speed) }
    }
    /** TC-043.1/TC-043.2: toggle immersive bounds without replacing the active player. */
    private fun changeFullscreen(enabled: Boolean) {
        if (enabled && !fullscreen) normalOrientation = resources.configuration.orientation
        fullscreen = enabled
        requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else if (normalOrientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        updateSystemBars()
        window.decorView.postDelayed({
            showEmbeddedControls()
            refreshProgress()
        }, 120)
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
    private fun showEmbeddedControls() {
        if (floating) return
        val overlay = activeOverlay ?: return
        overlay.visibility = View.VISIBLE
        controlsHide?.let(feedbackHandler::removeCallbacks)
        val hide = Runnable {
            if (FullscreenControlsPolicy.shouldAutoHide(fullscreen, floating)) overlay.visibility = View.GONE
        }
        controlsHide = hide
        if (FullscreenControlsPolicy.shouldAutoHide(fullscreen, floating)) feedbackHandler.postDelayed(hide, FullscreenControlsPolicy.AUTO_HIDE_DELAY_MS)
    }
    private fun showGestureFeedback(action: FullscreenPlaybackAction, positionMs: Long) {
        val overlay = activeOverlay ?: return
        val panel = overlay.findViewById<View>(R.id.player_gesture_feedback) ?: return
        val (label, icon) = when (action) {
            FullscreenPlaybackAction.REWIND -> "快退" to androidx.media3.ui.R.drawable.exo_icon_rewind
            FullscreenPlaybackAction.FORWARD -> "快进" to androidx.media3.ui.R.drawable.exo_icon_fastforward
            FullscreenPlaybackAction.PAUSE -> "已暂停" to androidx.media3.ui.R.drawable.exo_icon_pause
            FullscreenPlaybackAction.PLAY -> "继续播放" to androidx.media3.ui.R.drawable.exo_icon_play
            FullscreenPlaybackAction.NONE -> return
        }
        overlay.findViewById<android.widget.ImageView>(R.id.player_gesture_icon)?.setImageResource(icon)
        overlay.findViewById<TextView>(R.id.player_gesture_action)?.text = label
        overlay.findViewById<TextView>(R.id.player_gesture_position)?.text = formatTime(positionMs)
        panel.visibility = View.VISIBLE
        feedbackHide?.let(feedbackHandler::removeCallbacks)
        feedbackHide = Runnable { panel.visibility = View.GONE }
        feedbackHandler.postDelayed(feedbackHide!!, 1_100L)
    }
    private fun applyFullscreenSwipe(deltaX: Float, deltaY: Float): Boolean {
        if (!fullscreen) return false
        val seek = FullscreenPlaybackGesture.seekForSwipe(
            deltaX,
            deltaY,
            80f * resources.displayMetrics.density,
            player?.currentPosition ?: return false,
            player?.duration?.coerceAtLeast(0L) ?: 0L
        ) ?: return false
        val current = player ?: return false
        val before = current.currentPosition
        val action = seek.action
        val target = seek.targetMs
        current.seekTo(target)
        lastEmbeddedControl = if (action == FullscreenPlaybackAction.REWIND) {
            "gesture-rewind:$before->$target"
        } else "gesture-forward:$before->$target"
        task?.let { TorrentTasks.prioritizeSeek(it, target, current.duration.coerceAtLeast(0L)) }
        showEmbeddedControls()
        refreshProgress(target)
        showGestureFeedback(action, target)
        return true
    }
    @Composable
    private fun VideoSurface(modifier: Modifier, onQuality: () -> Unit = {}, onFiles: () -> Unit) {
        AndroidView(factory = { context ->
            android.widget.FrameLayout(context).apply {
                val surface = android.view.LayoutInflater.from(context).inflate(R.layout.player_surface, this, false) as PlayerView
                addView(surface, android.widget.FrameLayout.LayoutParams(-1, -1))
                val overlay = android.view.LayoutInflater.from(context).inflate(R.layout.player_overlay_controls, this, false)
                addView(overlay, android.widget.FrameLayout.LayoutParams(-1, -1))
                activeView = surface
                activeOverlay = overlay
                surface.apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                useController = false
                var gestureDownX = 0f
                var gestureDownY = 0f
                var gestureDownAt = 0L
                var gestureMoved = false
                val gestureTouchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                val swipeThreshold = 80f * resources.displayMetrics.density
                setOnTouchListener { _, event ->
                    if (!fullscreen) return@setOnTouchListener false
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            gestureDownX = event.x
                            gestureDownY = event.y
                            gestureDownAt = event.eventTime
                            gestureMoved = false
                            true
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            val dx = event.x - gestureDownX
                            val dy = event.y - gestureDownY
                            if (kotlin.math.abs(dx) > gestureTouchSlop || kotlin.math.abs(dy) > gestureTouchSlop) gestureMoved = true
                            true
                        }
                        android.view.MotionEvent.ACTION_UP -> {
                            val dx = event.x - gestureDownX
                            val dy = event.y - gestureDownY
                            val isSwipe = FullscreenPlaybackGesture.isHorizontalSwipe(dx, dy, swipeThreshold)
                            if (isSwipe) {
                                applyFullscreenSwipe(dx, dy)
                            } else if (!gestureMoved && event.eventTime - gestureDownAt in 0L..500L &&
                                kotlin.math.abs(dx) <= gestureTouchSlop && kotlin.math.abs(dy) <= gestureTouchSlop) {
                                val action = FullscreenPlaybackGesture.tap(player?.playWhenReady == true)
                                val shouldPlay = action == FullscreenPlaybackAction.PLAY
                                lastEmbeddedControl = if (shouldPlay) "gesture-play" else "gesture-pause"
                                requestPlayback(shouldPlay)
                                showEmbeddedControls()
                                refreshProgress()
                                showGestureFeedback(action, player?.currentPosition ?: 0L)
                            }
                            true
                        }
                        android.view.MotionEvent.ACTION_CANCEL -> true
                        else -> true
                    }
                }
                setOnClickListener {
                    if (!fullscreen) overlay.visibility = if (overlay.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
                if (player is VlcTorrentPlayer) findViewById<View>(androidx.media3.ui.R.id.exo_shutter)?.visibility = View.GONE
                player?.let { this.player = it }
                }
                overlay.findViewById<View>(R.id.player_fullscreen).setOnClickListener { changeFullscreen(!fullscreen) }
                overlay.findViewById<View>(R.id.player_files).setOnClickListener { onFiles() }
                overlay.findViewById<View>(R.id.player_speed).setOnClickListener { cycleSpeed() }
                overlay.findViewById<View>(R.id.player_next).setOnClickListener { playNextStored() }
                overlay.findViewById<View>(R.id.player_previous).setOnClickListener { playPreviousStored() }
                overlay.findViewById<View>(R.id.player_favorite).setOnClickListener { toggleFavorite() }
                overlay.findViewById<View>(R.id.player_quality).setOnClickListener { onQuality() }
                overlay.findViewById<View>(R.id.player_tracks).setOnClickListener { showTrackMenu() }
                overlay.findViewById<View>(R.id.player_rewind).setOnClickListener {
                    val current = player ?: return@setOnClickListener
                    val before = current.currentPosition
                    val target = FullscreenPlaybackGesture.rewindTarget(before)
                    lastEmbeddedControl = "rewind:$before->$target"
                    current.seekTo(target)
                    task?.let { TorrentTasks.prioritizeSeek(it, target, current.duration.coerceAtLeast(0L)) }
                    showEmbeddedControls()
                    refreshProgress(target)
                    showGestureFeedback(FullscreenPlaybackAction.REWIND, target)
                }
                overlay.findViewById<View>(R.id.player_forward).setOnClickListener {
                    val current = player ?: return@setOnClickListener
                    val before = current.currentPosition
                    val target = FullscreenPlaybackGesture.forwardTarget(before, current.duration.coerceAtLeast(0L))
                    lastEmbeddedControl = "forward:$before->$target"
                    current.seekTo(target)
                    task?.let { TorrentTasks.prioritizeSeek(it, target, current.duration.coerceAtLeast(0L)) }
                    showEmbeddedControls()
                    refreshProgress(target)
                    showGestureFeedback(FullscreenPlaybackAction.FORWARD, target)
                }
                overlay.findViewById<View>(R.id.player_play_pause).setOnClickListener {
                    val shouldPlay = player?.playWhenReady != true
                    lastEmbeddedControl = if (shouldPlay) "play" else "pause"
                    requestPlayback(shouldPlay)
                    showEmbeddedControls()
                    refreshProgress()
                    showGestureFeedback(if (shouldPlay) FullscreenPlaybackAction.PLAY else FullscreenPlaybackAction.PAUSE, player?.currentPosition ?: 0L)
                }
                overlay.findViewById<androidx.media3.ui.DefaultTimeBar>(R.id.player_progress).addListener(object : androidx.media3.ui.TimeBar.OnScrubListener {
                    override fun onScrubStart(timeBar: androidx.media3.ui.TimeBar, position: Long) {
                        scrubbing = true; resumeAfterScrub = this@PlayerActivity.player?.playWhenReady == true
                        this@PlayerActivity.player?.pause()
                    }
                    override fun onScrubMove(timeBar: androidx.media3.ui.TimeBar, position: Long) {
                        overlay.findViewById<TextView>(R.id.player_position).text = formatTime(position)
                    }
                    override fun onScrubStop(timeBar: androidx.media3.ui.TimeBar, position: Long, canceled: Boolean) {
                        if (!canceled) {
                            this@PlayerActivity.player?.seekTo(position)
                            val scheduled = task?.let { TorrentTasks.prioritizeSeek(it, position, this@PlayerActivity.player?.duration ?: 0L) } == true
                            lastEmbeddedControl = "scrub:$position scheduled=$scheduled"
                        }
                        scrubbing = false
                        if (resumeAfterScrub) this@PlayerActivity.player?.play()
                    }
                })
            }
        }, update = { view ->
            val surface = view.findViewById<PlayerView>(R.id.video_surface)
            val overlay = view.findViewById<View>(R.id.player_controls_overlay)
            val playerChanged = surface.player !== player
            if (surface.useController) surface.useController = false
            if (playerChanged) {
                surface.player = player
                if (player != null && !floating) showEmbeddedControls()
            }
            if (player is VlcTorrentPlayer) surface.findViewById<View>(androidx.media3.ui.R.id.exo_shutter)?.visibility = View.GONE
            overlay.findViewById<TextView>(R.id.player_speed).text = "${speed}×"
            overlay.findViewById<View>(R.id.player_fullscreen).contentDescription = if (fullscreen) "退出全屏" else "全屏播放"
        }, onRelease = { view ->
            val releasedSurface = view.findViewById<PlayerView>(R.id.video_surface)
            val releasedOverlay = view.findViewById<View>(R.id.player_controls_overlay)
            if (activeView === releasedSurface) activeView = null
            if (activeOverlay === releasedOverlay) activeOverlay = null
            releasedSurface.player = null
        }, modifier = modifier.background(Color.Black))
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
                    vlc.selectAudioTrack(-1)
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
    /** TC-043.3: publish current position, duration, buffered position and cache ranges. */
    private fun refreshProgress(positionOverrideMs: Long? = null) {
        val view=activeOverlay ?: return
        val t=task
        val f=t?.files?.firstOrNull { it.index==t.playingIndex }
        val link=if(t!=null && f!=null) StoredVideos.fileSource(t,f) else t?.source.orEmpty()
        val favorite=isFavoriteLink(link)
        view.findViewById<android.widget.ImageButton>(R.id.player_favorite)?.apply { setImageResource(if(favorite)R.drawable.ic_heart_filled else R.drawable.ic_heart_outline);contentDescription=if(favorite)"取消收藏" else "收藏视频" }
        if(f!=null) {
            val known = mediaFactsFor(link, t, f)
            val duration=player?.duration?.takeIf{it>0} ?: known.first
            val height=player?.videoSize?.height?.takeIf{it>0} ?: known.second
            val percent=(f.done.toDouble()*100/f.size.coerceAtLeast(1)).coerceIn(0.0,100.0)
            view.findViewById<TextView>(R.id.player_resource_info)?.apply {
                text="${if(duration>0)historyTime(duration) else "时长读取中"} · ${if(height>0) "${height}P" else "分辨率读取中"} · ${bytes(f.size)} · ${"%.1f".format(percent)}% · 下载 ${bytes(t?.payloadRate?.toLong() ?: 0L)}/秒"
                typeface=DisplaySettings.typeface(this@PlayerActivity)
            }
            val coverage = if (t != null && t.complete && StoredVideos.verifiedLocalFile(t, f) != null) {
                listOf(CacheRange(0L, f.size))
            } else if (t != null) TorrentTasks.verifiedRanges(t, f) else emptyList()
            view.findViewById<CacheCoverageView>(R.id.player_cache_coverage)?.submit(
                coverage, f.size, CacheCoverage.describe(coverage, f.size, duration)
            )
            if(player?.isPlaying==true && System.currentTimeMillis()-lastHistoryAt>5000) {lastHistoryAt=System.currentTimeMillis();LibraryStore.addPlayback(this,f.path.substringAfterLast('/'),link,player?.currentPosition ?: 0,duration)}
        }
        for((id,size) in listOf(R.id.player_position to 12f,R.id.player_duration to 12f,R.id.player_speed to 13f,R.id.player_quality to 11f,R.id.player_resource_info to 13f)) view.findViewById<TextView>(id)?.apply { typeface=DisplaySettings.typeface(this@PlayerActivity);setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,size*DisplaySettings.scale(this@PlayerActivity)) }
        val current=player ?: return
        if (scrubbing) return
        val file = t?.files?.firstOrNull { it.index == t.playingIndex }
        val source = if (t != null && file != null) StoredVideos.fileSource(t, file) else t?.source.orEmpty()
        val known = if (t != null && file != null) mediaFactsFor(source, t, file).first else 0L
        val duration = current.duration.takeIf { it > 0 }
            ?: known.takeIf { it > 0 }
            ?: 0L
        view.findViewById<androidx.media3.ui.DefaultTimeBar>(R.id.player_progress)?.let {
            val displayPosition = if (t?.renderedFrameAt == 0L) 0L else current.currentPosition.coerceAtLeast(0L)
            val resolvedPosition = positionOverrideMs ?: displayPosition
            it.setDuration(duration); it.setPosition(resolvedPosition.coerceIn(0L, duration.takeIf { d -> d > 0L } ?: Long.MAX_VALUE)); it.setBufferedPosition(current.bufferedPosition)
            it.isEnabled = duration > 0
        }
        val displayPosition = if (t?.renderedFrameAt == 0L) 0L else current.currentPosition.coerceAtLeast(0L)
        view.findViewById<TextView>(R.id.player_position)?.text = formatTime(positionOverrideMs ?: displayPosition)
        view.findViewById<TextView>(R.id.player_duration)?.text = formatTime(duration)
        view.findViewById<android.widget.ImageButton>(R.id.player_play_pause)?.apply {
            setImageResource(if (current.playWhenReady) androidx.media3.ui.R.drawable.exo_icon_pause else androidx.media3.ui.R.drawable.exo_icon_play)
            contentDescription = if (current.playWhenReady) "暂停" else "播放"
        }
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
        releasePlayer()
        task?.let { if (attached) { it.viewers = (it.viewers - 1).coerceAtLeast(0); attached = false } }
        super.onStop()
    }
    override fun onDestroy() {
        feedbackHide?.let { feedbackHandler.removeCallbacks(it) }
        feedbackHide = null
        controlsHide?.let { feedbackHandler.removeCallbacks(it) }
        controlsHide = null
        releasePlayer(); task?.let { if (attached) { it.viewers = (it.viewers - 1).coerceAtLeast(0); attached = false }; it.lastUsed = System.currentTimeMillis() }
        TorrentTasks.persist()
        if (activePlayer.get() === this) activePlayer.clear()
        super.onDestroy()
    }
    private fun bytes(value: Long): String = when {
        value >= 1024 * 1024 * 1024 -> "%.1f GB".format(value / (1024.0 * 1024 * 1024))
        value >= 1024 * 1024 -> "%.1f MB".format(value / (1024.0 * 1024))
        value >= 1024 -> "%.1f KB".format(value / 1024.0)
        else -> "$value B"
    }
}
