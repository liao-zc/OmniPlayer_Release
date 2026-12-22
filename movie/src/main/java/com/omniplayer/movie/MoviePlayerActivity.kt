package com.omniplayer.movie

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import com.omniplayer.core.DisplaySettings
import com.omniplayer.core.ui.OmniPageHeader
import com.omniplayer.core.media.PlaybackCommands
import com.omniplayer.core.media.PlaybackControlsPolicy
import com.omniplayer.core.media.CachedContentTimelineView
import com.omniplayer.core.media.PlayerControlsOverlay
import com.omniplayer.core.media.PlayerControlButton
import com.omniplayer.core.media.PlayerGestureLayer
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadRequest
import com.omniplayer.core.media.MediaDownloadTask
import com.omniplayer.media.AdaptiveMediaDownload
import com.omniplayer.media.MediaDownloadRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Movie-owned player for direct media. Network-site playback stays in its own feature. */
@UnstableApi
class MoviePlayerActivity : ComponentActivity() {
    private var player: ExoPlayer? = null
    private var fullscreen by mutableStateOf(false)
    private var speed by mutableFloatStateOf(1f)
    private var savedPosition by mutableLongStateOf(0L)
    private var autoCacheId = ""
    private var cacheRetained = false
    private var playbackUrl = ""
    private var mediaTitle = ""
    private var playWhenReadyOnSave = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playbackUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        mediaTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "\u5f71\u89c6\u64ad\u653e" }
        if (playbackUrl.isBlank()) { finish(); return }
        savedPosition = savedInstanceState?.getLong(STATE_POSITION)
            ?: intent.getLongExtra(EXTRA_POSITION, MovieLibrary.history(this).firstOrNull { it.url == playbackUrl }?.positionMs ?: 0L)
        speed = savedInstanceState?.getFloat(STATE_SPEED) ?: 1f
        playWhenReadyOnSave = savedInstanceState?.getBoolean(STATE_PLAYING) ?: true
        autoCacheId = savedInstanceState?.getString(STATE_CACHE_ID) ?: playbackUrl.hashCode().toUInt().toString(16)
        cacheRetained = savedInstanceState?.getBoolean(STATE_CACHE_RETAINED) ?: false

        val headers = runCatching {
            val json = JSONObject(intent.getStringExtra(EXTRA_HEADERS).orEmpty())
            buildMap { json.keys().forEach { key -> put(key, json.optString(key)) } }
        }.getOrDefault(emptyMap())
        val local = intent.getBooleanExtra(EXTRA_LOCAL, false)
        val cacheTaskId = intent.getStringExtra(EXTRA_CACHE_TASK_ID).orEmpty()
        val cacheRoot = intent.getStringExtra(EXTRA_CACHE_ROOT).orEmpty()
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        when {
            cacheTaskId.isNotBlank() -> exo.setMediaSource(AdaptiveMediaDownload.openPlaybackFactory(
                this, cacheTaskId, cacheRoot, "movie"
            ).let { androidx.media3.exoplayer.source.DefaultMediaSourceFactory(it) }
                .createMediaSource(MediaItem.fromUri(playbackUrl)))
            local -> exo.setMediaItem(MediaItem.fromUri(if (playbackUrl.startsWith("content://")) Uri.parse(playbackUrl) else Uri.fromFile(File(playbackUrl))))
            else -> {
                val upstream = DefaultHttpDataSource.Factory()
                    .setConnectTimeoutMs(15_000)
                    .setReadTimeoutMs(30_000)
                    .setAllowCrossProtocolRedirects(true)
                    .setDefaultRequestProperties(headers)
                val source = AdaptiveMediaDownload.openAutoPlaybackFactory(
                    this, autoCacheId, "movie", DefaultDataSource.Factory(this, upstream)
                )
                exo.setMediaSource(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(source)
                    .createMediaSource(MediaItem.fromUri(playbackUrl)))
            }
        }
        exo.prepare()
        exo.seekTo(savedPosition.coerceAtLeast(0L))
        exo.setPlaybackSpeed(speed)
        exo.playWhenReady = playWhenReadyOnSave

        setContent {
            val configuration = LocalConfiguration.current
            val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val libraryRecord = remember(playbackUrl) {
                MovieLibrary.history(this@MoviePlayerActivity).firstOrNull { it.url == playbackUrl }
                    ?: MovieRecord(playbackUrl, mediaTitle, playbackUrl, intent.getStringExtra(EXTRA_SOURCE_NAME).orEmpty(),
                        intent.getStringExtra(EXTRA_POSTER).orEmpty(), headers = headers)
            }
            var favorite by remember(playbackUrl) {
                mutableStateOf(MovieLibrary.favorites(this@MoviePlayerActivity).any { it.url == playbackUrl })
            }
            var downloadTask by remember(playbackUrl) { mutableStateOf<MediaDownloadRecord?>(null) }
            var downloadTasks by remember(playbackUrl) { mutableStateOf(emptyList<MediaDownloadTask>()) }
            LaunchedEffect(playbackUrl) {
                while (true) {
                    downloadTasks = withContext(Dispatchers.IO) {
                        MediaDownloadGatewayRegistry.tasks(this@MoviePlayerActivity, "movie")
                    }
                    downloadTask = downloadTasks.firstOrNull { it.url == playbackUrl }
                        ?.let { row -> MediaDownloadRecord(
                                row.id, row.title, row.url, "", "", row.createdAt,
                                row.bytes, row.total, row.speed, row.status
                            ) }
                    delay(1_000L)
                }
            }
            var controlsVisible by remember { mutableStateOf(true) }
            var controlsRevision by remember { mutableIntStateOf(0) }
            var resourceLength by remember(playbackUrl) { mutableLongStateOf(0L) }
            var adaptiveStream by remember(playbackUrl) { mutableStateOf(AdaptiveMediaDownload.isAdaptiveUrl(playbackUrl)) }
            var timelineRanges by remember(playbackUrl) { mutableStateOf(emptyList<Pair<Long, Long>>()) }
            var timelineLength by remember(playbackUrl) { mutableLongStateOf(0L) }
            var showTracks by remember { mutableStateOf(false) }
            var showPlaylist by remember { mutableStateOf(false) }
            fun startOrToggleDownload() {
                val task = downloadTask
                when {
                    task == null -> MediaDownloadGatewayRegistry.enqueue(this@MoviePlayerActivity, MediaDownloadRequest(
                        id = libraryRecord.id, title = mediaTitle, url = playbackUrl,
                        sourceName = libraryRecord.sourceName, group = "movie", headers = headers
                    ))
                    task.status in setOf("downloading", "queued") -> MediaDownloadGatewayRegistry.pause(this@MoviePlayerActivity, "movie", task.id)
                    task.status != "completed" -> MediaDownloadGatewayRegistry.resume(this@MoviePlayerActivity, "movie", task.id)
                }
            }
            fun revealControls() {
                controlsVisible = true
                controlsRevision++
            }
            LaunchedEffect(fullscreen, controlsRevision) {
                if (fullscreen) {
                    delay(PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS)
                    controlsVisible = false
                }
            }
            LaunchedEffect(playbackUrl, local) {
                val result = withContext(Dispatchers.IO) {
                    if (local) MediaLengthProbe(localMediaLength(playbackUrl), false)
                    else probeMediaLength(playbackUrl, headers)
                }
                resourceLength = result.length
                adaptiveStream = adaptiveStream || result.adaptive
            }
            var cacheSummary by remember(playbackUrl) { mutableStateOf("") }
            LaunchedEffect(playbackUrl, cacheTaskId, autoCacheId, local) {
                while (true) {
                    val coverage = if (local) null else withContext(Dispatchers.IO) {
                        AdaptiveMediaDownload.cachedMediaCoverage(
                            this@MoviePlayerActivity, cacheTaskId.ifBlank { autoCacheId }, cacheRoot,
                            "movie", playbackUrl, autoPlayback = cacheTaskId.isBlank() && !local
                        )
                    }
                    val storedBytes = if (local) localMediaLength(playbackUrl) else withContext(Dispatchers.IO) {
                        AdaptiveMediaDownload.cachedByteCount(
                            this@MoviePlayerActivity, cacheTaskId.ifBlank { autoCacheId }, cacheRoot,
                            "movie", autoPlayback = cacheTaskId.isBlank()
                        )
                    }
                    val task = downloadTask
                    val cachedBytes = maxOf(storedBytes, task?.bytes ?: 0L)
                    val totalBytes = when {
                        local -> storedBytes
                        (task?.total ?: 0L) > 0L -> task!!.total
                        resourceLength > 0L -> resourceLength
                        else -> coverage?.contentLength?.takeIf { it > 0L } ?: 0L
                    }
                    cacheSummary = "\u5df2\u7f13\u5b58 ${formatCacheBytes(cachedBytes)} / " +
                        if (totalBytes > 0L) formatCacheBytes(totalBytes) else "\u5b8c\u6574\u5927\u5c0f\u83b7\u53d6\u4e2d"
                    timelineRanges = when {
                        local && totalBytes > 0L -> listOf(0L to totalBytes)
                        task != null && !adaptiveStream && totalBytes > 0L && task.bytes > 0L -> listOf(0L to task.bytes.coerceAtMost(totalBytes))
                        !adaptiveStream && coverage != null -> coverage.ranges
                        else -> emptyList()
                    }
                    timelineLength = when {
                        totalBytes > 0L && (local || task != null) -> totalBytes
                        !adaptiveStream && resourceLength > 0L -> resourceLength
                        !adaptiveStream -> coverage?.contentLength?.takeIf { it > 0L } ?: 0L
                        else -> 0L
                    }
                    delay(1_000L)
                }
            }
            BackHandler(enabled = fullscreen) { applyFullscreen(false) }
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = Color.Black) {
                    Column(Modifier.fillMaxSize().background(Color.Black)) {
                        if (!fullscreen) OmniPageHeader(
                            title = mediaTitle,
                            onBack = { finish() },
                            containerColor = Color(0xFF15191D),
                            contentColor = Color.White
                        )
                        val height = if (landscape) minOf(configuration.screenHeightDp - 100, configuration.screenWidthDp * 9 / 16).coerceAtLeast(120).dp
                            else (configuration.screenWidthDp * 9 / 16).coerceAtLeast(160).dp
                        Box(
                            if (fullscreen) Modifier.fillMaxWidth().weight(1f)
                            else Modifier.fillMaxWidth().height(height + 92.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            PlayerGestureLayer(
                                player = exo,
                                modifier = Modifier.fillMaxSize(),
                                onInteraction = ::revealControls,
                                onTogglePlay = { PlaybackCommands.toggle(exo); revealControls() },
                                onSeekTo = { PlaybackCommands.seekTo(exo, it) },
                                onVolumeChange = { exo.volume = it },
                                volumeProvider = { exo.volume }
                            ) {
                                Box(Modifier.fillMaxSize()) {
                                    AndroidView(
                                        modifier = Modifier.fillMaxWidth().then(if (fullscreen) Modifier.fillMaxHeight() else Modifier.height(height)).align(Alignment.TopCenter),
                                        factory = { context -> PlayerView(context).apply {
                                            player = exo
                                            useController = false
                                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                        } },
                                        update = { view -> if (view.player !== exo) view.player = exo }
                                    )
                                    PlayerControlsOverlay(
                                        player = exo,
                                        title = if (fullscreen) mediaTitle else "",
                                        visible = !fullscreen || controlsVisible,
                                        fullscreen = fullscreen,
                                        infoText = cacheSummary,
                                        onToggleFullscreen = { applyFullscreen(!fullscreen); revealControls() },
                                        onUserInteraction = ::revealControls,
                                        onPrev = { playHistoryNeighbor(-1); revealControls() },
                                        onNext = { playHistoryNeighbor(1); revealControls() },
                                        onPlayPause = { PlaybackCommands.toggle(exo); revealControls() },
                                        speed = speed,
                                        onSpeedSelected = { speed = it; PlaybackCommands.setSpeed(exo, it); revealControls() },
                                        actionContent = {
                                            PlayerControlButton({ revealControls(); showTrackSelection(C.TRACK_TYPE_VIDEO, "\u753b\u8d28") }, Icons.Default.HighQuality, "\u753b\u8d28\u9009\u62e9", Modifier.weight(1f))
                                            PlayerControlButton({ revealControls(); showTracks = true }, Icons.Default.Subtitles, "\u97f3\u8f68\u4e0e\u5b57\u5e55", Modifier.weight(1f))
                                        },
                                        controlsContent = {
                                            PlayerControlButton({ revealControls(); showPlaylist = true }, Icons.Default.PlaylistPlay, "\u6587\u4ef6\u5217\u8868", Modifier.weight(1f))
                                            PlayerControlButton({ revealControls();
                                                val matches = MovieLibrary.favorites(this@MoviePlayerActivity)
                                                    .filter { it.url == playbackUrl || it.id == libraryRecord.id }
                                                if (matches.isEmpty()) MovieLibrary.addFavorite(this@MoviePlayerActivity, libraryRecord)
                                                else matches.forEach { MovieLibrary.remove(this@MoviePlayerActivity, MovieLibrary.FAVORITES_KEY, it.recordKey) }
                                                favorite = matches.isEmpty()
                                            }, if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                                if (favorite) "\u53d6\u6d88\u6536\u85cf" else "\u6536\u85cf", Modifier.weight(1f),
                                                if (favorite) Color(0xFFE53935) else Color.White)
                                        },
                                        timelineOverlay = {
                                            AndroidView(
                                                factory = { context -> CachedContentTimelineView(context) },
                                                update = { it.submit(timelineRanges, timelineLength, "\u5f71\u7247\u7f13\u5b58\u6216\u4e0b\u8f7d\u4f4d\u7f6e") },
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth().then(if (fullscreen) Modifier.fillMaxHeight() else Modifier.height(92.dp)).align(Alignment.BottomCenter)
                                    )
                                }
                            }
                        }
                        if (!fullscreen) Card(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text("文件列表", style = MaterialTheme.typography.bodyMedium)
                                val currentTasks = downloadTasks.filter { it.url == playbackUrl }
                                if (currentTasks.isEmpty()) {
                                    Text("当前播放内容尚未加入下载任务", style = MaterialTheme.typography.bodySmall)
                                }
                                currentTasks.forEach { task ->
                                    Text(task.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    IconButton(onClick = {
                                        startOrToggleDownload()
                                        revealControls()
                                    }, enabled = downloadTask?.status != "completed") {
                                        Icon(
                                            Icons.Default.Download,
                                            contentDescription = when (downloadTask?.status) {
                                                "downloading", "queued" -> "暂停影视下载"
                                                else -> "下载影视"
                                            },
                                            tint = if (downloadTask?.status in setOf("downloading", "queued")) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                        if (!fullscreen && !landscape) Spacer(Modifier.weight(1f))
                        if (!fullscreen && landscape) Spacer(Modifier.weight(1f))
                    }
                }
                if (showTracks) AlertDialog(
                    onDismissRequest = { showTracks = false },
                    title = { Text("\u97f3\u8f68\u4e0e\u5b57\u5e55") },
                    text = {
                        Column {
                            TextButton(onClick = { showTracks = false; showTrackSelection(C.TRACK_TYPE_AUDIO, "\u97f3\u8f68") }) { Text("\u9009\u62e9\u97f3\u8f68") }
                            TextButton(onClick = { showTracks = false; showTrackSelection(C.TRACK_TYPE_TEXT, "\u5b57\u5e55") }) { Text("\u9009\u62e9\u5b57\u5e55") }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showTracks = false }) { Text("\u5173\u95ed") } }
                )
                if (showPlaylist) AlertDialog(
                    onDismissRequest = { showPlaylist = false },
                    title = { Text("\u6587\u4ef6\u5217\u8868") },
                    text = {
                        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                            val currentTasks = downloadTasks.filter { it.url == playbackUrl }
                            if (currentTasks.isEmpty()) Text("当前播放内容没有下载任务", modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                            currentTasks.forEach { task ->
                                Text(task.title, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showPlaylist = false }) { Text("\u5173\u95ed") } }
                )
            }
        }
    }

    private fun showTrackSelection(trackType: Int, label: String) {
        val available = player?.currentTracks?.groups.orEmpty().filter { it.type == trackType }
            .any { group -> (0 until group.length).any(group::isTrackSupported) }
        if (!available) {
            android.widget.Toast.makeText(this, "\u5f53\u524d\u5f71\u7247\u6ca1\u6709\u53ef\u9009\u7684$label", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { TrackSelectionDialogBuilder(this, label, checkNotNull(player), trackType).build().show() }
            .onFailure { android.widget.Toast.makeText(this, "\u65e0\u6cd5\u6253\u5f00$label\u9009\u62e9", android.widget.Toast.LENGTH_SHORT).show() }
    }

    private fun playHistoryNeighbor(offset: Int) {
        val rows = MovieLibrary.history(this).filter { it.kind == MovieRecord.KIND_PLAY }
        val index = rows.indexOfFirst { it.url == playbackUrl }
        val target = rows.getOrNull(index + offset)
        if (target == null) {
            android.widget.Toast.makeText(this, "\u6ca1\u6709\u66f4\u591a\u5f71\u7247", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(android.content.Intent(this, MoviePlayerActivity::class.java)
            .putExtra(EXTRA_URL, target.url).putExtra(EXTRA_TITLE, target.title)
            .putExtra(EXTRA_HEADERS, JSONObject(target.headers).toString())
            .putExtra(EXTRA_SOURCE_NAME, target.sourceName).putExtra(EXTRA_POSTER, target.poster)
            .putExtra(EXTRA_POSITION, target.positionMs))
        finish()
    }

    private fun localMediaLength(value: String): Long = runCatching {
        if (value.startsWith("content://", true)) {
            contentResolver.openFileDescriptor(Uri.parse(value), "r")?.use { it.statSize } ?: 0L
        } else {
            val path = if (value.startsWith("file://", true)) Uri.parse(value).path.orEmpty() else value
            File(path).takeIf(File::isFile)?.length() ?: 0L
        }
    }.getOrDefault(0L).coerceAtLeast(0L)

    private data class MediaLengthProbe(val length: Long, val adaptive: Boolean)

    private fun probeMediaLength(value: String, headers: Map<String, String>): MediaLengthProbe {
        if (AdaptiveMediaDownload.isAdaptiveUrl(value)) return MediaLengthProbe(0L, true)
        val url = runCatching { java.net.URL(value) }.getOrNull() ?: return MediaLengthProbe(0L, false)
        fun probe(method: String, range: String? = null): MediaLengthProbe {
            val connection = url.openConnection() as? java.net.HttpURLConnection ?: return MediaLengthProbe(0L, false)
            return try {
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                connection.requestMethod = method
                headers.forEach(connection::setRequestProperty)
                if (range != null) connection.setRequestProperty("Range", range)
                val status = connection.responseCode
                val contentType = connection.contentType.orEmpty().lowercase()
                val adaptive = contentType.contains("mpegurl") || contentType.contains("dash+xml")
                val rangeTotal = Regex("/(\\d+)$").find(connection.getHeaderField("Content-Range").orEmpty())
                    ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val length = when {
                    adaptive -> 0L
                    rangeTotal > 0L -> rangeTotal
                    method == "HEAD" && status in 200..299 -> connection.contentLengthLong
                    status == 200 -> connection.contentLengthLong
                    else -> 0L
                }.coerceAtLeast(0L)
                MediaLengthProbe(length, adaptive)
            } catch (_: Exception) {
                MediaLengthProbe(0L, false)
            } finally { connection.disconnect() }
        }
        val head = probe("HEAD")
        return if (head.length > 0L || head.adaptive) head else probe("GET", "bytes=0-0")
    }

    private fun applyFullscreen(enabled: Boolean) {
        fullscreen = enabled
        requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            bars.hide(WindowInsetsCompat.Type.systemBars())
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else bars.show(WindowInsetsCompat.Type.systemBars())
        window.decorView.post { window.decorView.systemUiVisibility = if (enabled) View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY else 0 }
    }

    private fun formatCacheBytes(bytes: Long): String = when {
        bytes.coerceAtLeast(0L) >= 1024L * 1024 -> "%.1f MB".format(bytes.coerceAtLeast(0L) / 1024.0 / 1024.0)
        bytes.coerceAtLeast(0L) >= 1024L -> "%.0f KB".format(bytes.coerceAtLeast(0L) / 1024.0)
        else -> "${bytes.coerceAtLeast(0L)} B"
    }

    override fun onSaveInstanceState(outState: Bundle) {
        player?.let {
            savedPosition = it.currentPosition
            playWhenReadyOnSave = it.playWhenReady
            MovieLibrary.updateProgress(this, playbackUrl, it.currentPosition, it.duration.coerceAtLeast(0L))
        }
        outState.putLong(STATE_POSITION, savedPosition)
        outState.putFloat(STATE_SPEED, speed)
        outState.putBoolean(STATE_PLAYING, playWhenReadyOnSave)
        outState.putString(STATE_CACHE_ID, autoCacheId)
        outState.putBoolean(STATE_CACHE_RETAINED, cacheRetained)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        player?.let {
            savedPosition = it.currentPosition
            playWhenReadyOnSave = it.playWhenReady
            MovieLibrary.updateProgress(this, playbackUrl, savedPosition, it.duration.coerceAtLeast(0L))
            if (!isChangingConfigurations) it.pause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        if (autoCacheId.isNotBlank() && !intent.getBooleanExtra(EXTRA_LOCAL, false) && intent.getStringExtra(EXTRA_CACHE_TASK_ID).isNullOrBlank()) {
            runCatching { AdaptiveMediaDownload.finishAutoPlayback(this, autoCacheId, "movie", cacheRetained) }
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "movie-player-url"
        const val EXTRA_TITLE = "movie-player-title"
        const val EXTRA_HEADERS = "movie-player-headers"
        const val EXTRA_POSITION = "movie-player-position"
        const val EXTRA_SOURCE_NAME = "movie-player-source-name"
        const val EXTRA_POSTER = "movie-player-poster"
        const val EXTRA_LOCAL = "movie-player-local"
        const val EXTRA_CACHE_TASK_ID = "movie-player-cache-task-id"
        const val EXTRA_CACHE_ROOT = "movie-player-cache-root"
        private const val STATE_POSITION = "movie-player-state-position"
        private const val STATE_SPEED = "movie-player-state-speed"
        private const val STATE_PLAYING = "movie-player-state-playing"
        private const val STATE_CACHE_ID = "movie-player-state-cache-id"
        private const val STATE_CACHE_RETAINED = "movie-player-state-cache-retained"

        fun launch(context: android.content.Context, record: MediaDownloadRecord) {
            val intent = android.content.Intent(context, MoviePlayerActivity::class.java)
                .putExtra(EXTRA_URL, record.url)
                .putExtra(EXTRA_TITLE, record.title)
                .putExtra(EXTRA_SOURCE_NAME, record.siteName)
                .putExtra(EXTRA_HEADERS, JSONObject(record.headers).toString())
            if (record.status == "completed" && (record.path.startsWith("media-cache://") || record.path.startsWith("network-cache://"))) {
                intent.putExtra(EXTRA_CACHE_TASK_ID, record.id).putExtra(EXTRA_CACHE_ROOT, record.rootPath)
            } else if (record.status == "completed") {
                intent.putExtra(EXTRA_URL, record.path).putExtra(EXTRA_LOCAL, true)
            }
            context.startActivity(intent)
        }
    }
}
