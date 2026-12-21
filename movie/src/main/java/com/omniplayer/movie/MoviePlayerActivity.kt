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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlaylistAdd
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.omniplayer.core.DisplaySettings
import com.omniplayer.core.media.PlaybackCommands
import com.omniplayer.core.media.PlayerControlsOverlay
import com.omniplayer.core.media.PlayerControlButton
import com.omniplayer.core.media.PlayerGestureLayer
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadRequest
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
        mediaTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "影视播放" }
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
            LaunchedEffect(playbackUrl) {
                while (true) {
                    downloadTask = withContext(Dispatchers.IO) {
                        MediaDownloadGatewayRegistry.tasks(this@MoviePlayerActivity, "movie")
                            .firstOrNull { it.url == playbackUrl }
                            ?.let { row -> MediaDownloadRecord(
                                row.id, row.title, row.url, "", "", row.createdAt,
                                row.bytes, row.total, row.speed, row.status
                            ) }
                    }
                    delay(1_000L)
                }
            }
            var cacheSummary by remember(playbackUrl) { mutableStateOf("") }
            LaunchedEffect(playbackUrl, cacheTaskId, autoCacheId) {
                if (local && cacheTaskId.isBlank()) return@LaunchedEffect
                while (true) {
                    val coverage = withContext(Dispatchers.IO) {
                        AdaptiveMediaDownload.cachedMediaCoverage(
                            this@MoviePlayerActivity,
                            cacheTaskId.ifBlank { autoCacheId },
                            cacheRoot,
                            "movie",
                            playbackUrl,
                            autoPlayback = cacheTaskId.isBlank() && !local
                        )
                    }
                    val bytes = coverage.ranges.sumOf { (start, end) -> (end - start).coerceAtLeast(0L) }
                    cacheSummary = if (bytes <= 0L) "" else "已缓存 ${formatCacheBytes(bytes)}" +
                        if (coverage.contentLength > 0L) " / ${formatCacheBytes(coverage.contentLength)}" else ""
                    delay(1_000L)
                }
            }
            BackHandler(enabled = fullscreen) { applyFullscreen(false) }
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = Color.Black) {
                    Column(Modifier.fillMaxSize().background(Color.Black)) {
                        if (!fullscreen) Row(
                            Modifier.fillMaxWidth().background(Color(0xFF15191D)).padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回", tint = Color.White) }
                            Text(mediaTitle, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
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
                                onTogglePlay = { PlaybackCommands.toggle(exo) },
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
                                        visible = true,
                                        fullscreen = fullscreen,
                                        infoText = cacheSummary,
                                        onToggleFullscreen = { applyFullscreen(!fullscreen) },
                                        onPlayPause = { PlaybackCommands.toggle(exo) },
                                        speed = speed,
                                        onSpeedSelected = { speed = it; PlaybackCommands.setSpeed(exo, it) },
                                        actionContent = {
                                            PlayerControlButton({
                                                val matches = MovieLibrary.favorites(this@MoviePlayerActivity)
                                                    .filter { it.url == playbackUrl || it.id == libraryRecord.id }
                                                if (matches.isEmpty()) MovieLibrary.addFavorite(this@MoviePlayerActivity, libraryRecord)
                                                else matches.forEach { MovieLibrary.remove(this@MoviePlayerActivity, MovieLibrary.FAVORITES_KEY, it.recordKey) }
                                                favorite = matches.isEmpty()
                                            }, if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                                if (favorite) "取消收藏" else "收藏", Modifier.weight(1f),
                                                if (favorite) Color(0xFFE53935) else Color.White)
                                            PlayerControlButton({
                                                MovieLibrary.addToPlaylist(this@MoviePlayerActivity, libraryRecord)
                                                android.widget.Toast.makeText(this@MoviePlayerActivity, "已添加到播放列表", android.widget.Toast.LENGTH_SHORT).show()
                                            }, Icons.Default.PlaylistAdd, "添加到播放列表", Modifier.weight(1f))
                                        },
                                        controlsContent = {
                                            val task = downloadTask
                                            val downloading = task?.status in setOf("downloading", "queued")
                                            PlayerControlButton({
                                                if (task == null) {
                                                    MediaDownloadGatewayRegistry.enqueue(this@MoviePlayerActivity, MediaDownloadRequest(
                                                        id = libraryRecord.id,
                                                        title = mediaTitle,
                                                        url = playbackUrl,
                                                        sourceName = libraryRecord.sourceName,
                                                        group = "movie",
                                                        headers = headers
                                                    ))
                                                } else if (downloading) {
                                                    MediaDownloadGatewayRegistry.pause(this@MoviePlayerActivity, "movie", task.id)
                                                } else if (task.status != "completed") {
                                                    MediaDownloadGatewayRegistry.resume(this@MoviePlayerActivity, "movie", task.id)
                                                }
                                            }, Icons.Default.Download,
                                                if (task?.status == "completed") "已下载" else if (downloading) "暂停下载" else if (task == null) "下载" else "继续下载",
                                                Modifier.weight(1f), if (downloading) Color(0xFFE53935) else Color.White)
                                        },
                                        modifier = Modifier.fillMaxWidth().then(if (fullscreen) Modifier.fillMaxHeight() else Modifier.height(92.dp)).align(Alignment.BottomCenter)
                                    )
                                }
                            }
                        }
                        if (!fullscreen && !landscape) Spacer(Modifier.weight(1f))
                        if (!fullscreen && landscape) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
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
        bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
        bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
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
        player?.let { MovieLibrary.updateProgress(this, playbackUrl, it.currentPosition, it.duration.coerceAtLeast(0L)) }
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
