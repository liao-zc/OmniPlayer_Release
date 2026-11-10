package com.omniplayer.network

import com.omniplayer.network.model.*

import android.net.Uri
import android.os.Bundle
import android.content.pm.ActivityInfo
import android.view.View
import android.view.WindowManager
import android.view.LayoutInflater
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

/** Native Media3 player for explicitly linked public media. It never opens a site's embedded page or ad frame. */
class NetworkPlayerActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null
    private var trackedMediaUrl: String = ""
    private var fullScreen = false
    private var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rawUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        trackedMediaUrl = rawUrl
        val local = intent.getBooleanExtra(EXTRA_LOCAL, false)
        if (!local && !rawUrl.startsWith("https://", true) && !rawUrl.startsWith("http://", true)) { finish(); return }
        val initialPosition = savedInstanceState?.getLong("position") ?: intent.getLongExtra(EXTRA_POSITION, 0L)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "网络视频" }
        val siteName = intent.getStringExtra(EXTRA_SITE).orEmpty()
        val siteId = intent.getStringExtra(EXTRA_SITE_ID).orEmpty()
        val episodes = NetworkEpisodeJson.decode(intent.getStringExtra(EXTRA_EPISODES))
        val initialEpisodeId = intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID).orEmpty()
        val uri = if (local && !rawUrl.startsWith("content://")) Uri.fromFile(File(rawUrl)) else Uri.parse(rawUrl)
        val headers = buildMap {
            put("User-Agent", intent.getStringExtra(EXTRA_USER_AGENT).orEmpty().ifBlank { "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36" })
            put("Accept", "*/*")
            put("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            intent.getStringExtra(EXTRA_COOKIE)?.takeIf(String::isNotBlank)?.let { put("Cookie", it) }
            val referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()
            val playbackReferer = if (siteId == "bilibili") "https://www.bilibili.com/" else referer
            playbackReferer.takeIf(String::isNotBlank)?.let {
                put("Referer", it)
                runCatching { URL(it).let { url -> "${url.protocol}://${url.host}" } }
                    .getOrNull()?.let { origin -> put("Origin", origin) }
            }
        }
        val dataSource = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(headers)
        val player = ExoPlayer.Builder(this).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(DefaultDataSource.Factory(this, dataSource))).build()
        exoPlayer = player
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        com.omniplayer.core.media.PlaybackCommands.seekTo(player, initialPosition)
        player.playWhenReady = !intent.getBooleanExtra(EXTRA_TEST_HOLD, false)
        NetworkLibrary.recordHistory(this, NetworkRecord(rawUrl, title, rawUrl, siteName, intent.getStringExtra(EXTRA_POSTER).orEmpty(), initialPosition))
        originalOrientation = requestedOrientation
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = false
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF19A89E), background = Color.Black, surface = Color(0xFF17191B))) {
                var controlsVisible by remember { mutableStateOf(true) }
                var tick by remember { mutableIntStateOf(0) }
                var trackDialog by remember { mutableStateOf(false) }
                var speedMenu by remember { mutableStateOf(false) }
                var selectedTrackType by remember { mutableIntStateOf(C.TRACK_TYPE_AUDIO) }
                var gestureDelta by remember { mutableFloatStateOf(0f) }
                var dragging by remember { mutableStateOf(false) }
                var speed by remember { mutableFloatStateOf(1f) }
                var duration by remember { mutableLongStateOf(0L) }
                var position by remember { mutableLongStateOf(initialPosition) }
                var currentEpisodeId by remember { mutableStateOf(initialEpisodeId) }
                var currentTitle by remember { mutableStateOf(title) }
                var activeMediaUrl by remember { mutableStateOf(rawUrl) }
                var vipPrompt by remember { mutableStateOf(false) }
                var vipPromptIsVip by remember { mutableStateOf(false) }
                var episodeSwitching by remember { mutableStateOf(false) }
                val playerScope = rememberCoroutineScope()
                val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val density = LocalDensity.current.density
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(500)
                        tick++
                        val active = exoPlayer ?: break
                        duration = active.duration.takeIf { it > 0 } ?: duration
                        position = active.currentPosition.coerceAtLeast(0)
                        NetworkLibrary.updateProgress(this@NetworkPlayerActivity, activeMediaUrl, position, duration)
                    }
                }
                LaunchedEffect(controlsVisible, player.isPlaying, fullScreen) {
                    if (controlsVisible && com.omniplayer.core.media.PlaybackControlsPolicy.shouldAutoHideVideo(player.isPlaying, floating = false)) {
                        delay(com.omniplayer.core.media.PlaybackControlsPolicy.VIDEO_AUTO_HIDE_DELAY_MS)
                        controlsVisible = false
                    }
                }
                BackHandler(enabled = fullScreen) { setFullScreen(false); controlsVisible = true }
                val shownPosition = if (dragging) (position + (gestureDelta * duration / 450f).toLong()).coerceIn(0, duration.coerceAtLeast(0)) else position
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Box(
                            Modifier.fillMaxWidth().then(if (fullScreen) Modifier.weight(1f) else Modifier.height((LocalConfiguration.current.screenWidthDp * 9f / 16f).coerceAtLeast(190f).dp))
                                .pointerInput(duration, fullScreen) {
                                    detectHorizontalDragGestures(onHorizontalDrag = { change, amount ->
                                        change.consume(); dragging = true; gestureDelta += amount
                                    }, onDragEnd = {
                                        if (dragging) {
                                            val seek = com.omniplayer.core.media.FullscreenPlaybackPolicy.seekForSwipe(
                                                gestureDelta,
                                                0f,
                                                80f * density,
                                                position,
                                                duration
                                            )
                                            if (seek != null) position = com.omniplayer.core.media.PlaybackCommands.seekTo(player, seek.targetMs)
                                        }
                                        gestureDelta = 0f; dragging = false; controlsVisible = true
                                    }, onDragCancel = { gestureDelta = 0f; dragging = false })
                                }
                                .clickable {
                                    controlsVisible = true
                                    com.omniplayer.core.media.PlaybackCommands.toggle(player)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            AndroidView(factory = { context ->
                                (LayoutInflater.from(context).inflate(R.layout.network_player_view, null, false) as PlayerView).apply {
                                    useController = false
                                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    if (siteId == "bilibili") {
                                        // Some Bilibili transcodes carry an inverted frame orientation while
                                        // omitting rotation metadata. Correct the video surface only; keep all
                                        // player controls and episode labels upright.
                                        videoSurfaceView?.rotation = 180f
                                    }
                                    this.player = player
                                }
                            }, update = { if (it.player !== player) it.player = player }, modifier = Modifier.fillMaxSize())
                            if (dragging) Surface(color = Color(0x99000000), shape = MaterialTheme.shapes.medium) {
                                Text(if (gestureDelta < 0) "快退 ${formatTime(shownPosition)}" else "快进 ${formatTime(shownPosition)}", color = Color.White, modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp))
                            }
                            if (controlsVisible) {
                                if (!fullScreen) IconButton(onClick = { finish() }, modifier = Modifier.align(Alignment.TopStart).padding(4.dp)) { Icon(Icons.Default.ArrowBack, "返回", tint = Color.White) }
                                Text(currentTitle, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp, start = 56.dp, end = 56.dp))
                                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    IconButton(onClick = { playAdjacent(-1) }) { Icon(Icons.Default.SkipPrevious, "上一个", tint = Color.White, modifier = Modifier.size(30.dp)) }
                                    IconButton(onClick = { com.omniplayer.core.media.PlaybackCommands.seekBy(player, -10_000) }) { Icon(Icons.Default.FastRewind, "快退10秒", tint = Color.White, modifier = Modifier.size(34.dp)) }
                                    IconButton(onClick = { com.omniplayer.core.media.PlaybackCommands.toggle(player) }, modifier = Modifier.size(64.dp)) {
                                        Icon(if (player.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "播放暂停", tint = Color.White, modifier = Modifier.size(52.dp))
                                    }
                                    IconButton(onClick = { com.omniplayer.core.media.PlaybackCommands.seekBy(player, 10_000) }) { Icon(Icons.Default.FastForward, "快进10秒", tint = Color.White, modifier = Modifier.size(34.dp)) }
                                    IconButton(onClick = { playAdjacent(1) }) { Icon(Icons.Default.SkipNext, "下一个", tint = Color.White, modifier = Modifier.size(30.dp)) }
                                }
                                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xBB000000)).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(formatTime(shownPosition), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                    Slider(value = if (duration > 0) shownPosition.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                                        onValueChange = { position = it.toLong(); dragging = true },
                                        onValueChangeFinished = { com.omniplayer.core.media.PlaybackCommands.seekTo(player, position); dragging = false; controlsVisible = true },
                                        valueRange = 0f..duration.coerceAtLeast(1).toFloat(), modifier = Modifier.weight(1f).height(34.dp))
                                    Text(formatTime(duration), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        if (!fullScreen) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(siteName, color = Color.LightGray, modifier = Modifier.weight(1f), maxLines = 1)
                                Box {
                                    TextButton(onClick = { speedMenu = true }) { Text("${"%.2f".format(speed)}×") }
                                    DropdownMenu(speedMenu, onDismissRequest = { speedMenu = false }) {
                                        listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { rate -> DropdownMenuItem(text = { Text("${rate}×") }, onClick = { speed = rate; com.omniplayer.core.media.PlaybackCommands.setSpeed(player, rate); speedMenu = false }) }
                                    }
                                }
                                IconButton(onClick = { selectedTrackType = C.TRACK_TYPE_AUDIO; trackDialog = true }) { Icon(Icons.Default.VolumeUp, "音轨", tint = Color.White) }
                                IconButton(onClick = { selectedTrackType = C.TRACK_TYPE_TEXT; trackDialog = true }) { Icon(Icons.Default.Subtitles, "字幕", tint = Color.White) }
                                IconButton(onClick = { setFullScreen(true) }) { Icon(Icons.Default.Fullscreen, "全屏", tint = Color.White) }
                            }
                            Text(currentTitle, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                            if (episodes.isNotEmpty()) {
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    items(episodes, key = { it.id }) { episode ->
                                        val selected = episode.id == currentEpisodeId
                                        Surface(
                                            color = when {
                                                selected -> Color(0xFF087F79)
                                                episode.vipRequired -> Color(0xFF4A3A28)
                                                else -> Color(0xFF282C30)
                                            },
                                            shape = MaterialTheme.shapes.small,
                                            modifier = Modifier.clickable(enabled = !episodeSwitching) {
                                                if (!selected) playerScope.launch {
                                                    episodeSwitching = true
                                                    val selectedSite = NetworkSites.load(this@NetworkPlayerActivity).firstOrNull { it.id == siteId }
                                                        ?: NetworkSites.defaults.firstOrNull { it.id == siteId }
                                                    val resolved = selectedSite?.let {
                                                        runCatching {
                                                            withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                                NetworkMediaResolver.resolve(this@NetworkPlayerActivity, it, episode, title)
                                                            }
                                                        }.getOrNull()
                                                    }
                                                    if (resolved is ResolvedMedia.WebPage) {
                                                        vipPromptIsVip = false
                                                        vipPrompt = true
                                                    } else if (resolved == null) {
                                                        vipPromptIsVip = episode.vipRequired || NetworkCatalog.isVipRequired(episode.title + " " + episode.pageUrl)
                                                        vipPrompt = true
                                                    } else if (resolved is ResolvedMedia.Direct) {
                                                        val media = resolved.url
                                                        val episodeTitle = "$title - ${episode.title}"
                                                        player.setMediaItem(MediaItem.fromUri(media))
                                                        player.prepare()
                                                        player.playWhenReady = true
                                                        currentEpisodeId = episode.id
                                                        currentTitle = episodeTitle
                                                        activeMediaUrl = media
                                                        trackedMediaUrl = media
                                                        this@NetworkPlayerActivity.intent.putExtra(EXTRA_URL, media).putExtra(EXTRA_TITLE, episodeTitle)
                                                        position = 0L
                                                        duration = 0L
                                                        NetworkLibrary.addToPlaylist(this@NetworkPlayerActivity, NetworkRecord(episode.id, episodeTitle, media, siteName, this@NetworkPlayerActivity.intent.getStringExtra(EXTRA_POSTER).orEmpty()))
                                                        NetworkLibrary.recordHistory(this@NetworkPlayerActivity, NetworkRecord(episode.id, episodeTitle, media, siteName, this@NetworkPlayerActivity.intent.getStringExtra(EXTRA_POSTER).orEmpty()))
                                                    }
                                                    episodeSwitching = false
                                                }
                                            }
                                        ) {
                                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(episode.title, color = if (selected) Color.White else Color(0xFFE8EAED), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                                if (episode.vipRequired) {
                                                    Spacer(Modifier.width(5.dp))
                                                    Text("VIP", color = Color(0xFFFFC857), style = MaterialTheme.typography.labelSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (fullScreen && controlsVisible) {
                        Row(Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color(0x99000000), MaterialTheme.shapes.large), verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                TextButton(onClick = { speedMenu = true }) { Text("${"%.2f".format(speed)}×", color = Color.White) }
                                DropdownMenu(speedMenu, onDismissRequest = { speedMenu = false }) {
                                    listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { rate -> DropdownMenuItem(text = { Text("${rate}×") }, onClick = { speed = rate; com.omniplayer.core.media.PlaybackCommands.setSpeed(player, rate); speedMenu = false }) }
                                }
                            }
                            IconButton(onClick = { selectedTrackType = C.TRACK_TYPE_AUDIO; trackDialog = true }) { Icon(Icons.Default.VolumeUp, "音轨", tint = Color.White) }
                            IconButton(onClick = { selectedTrackType = C.TRACK_TYPE_TEXT; trackDialog = true }) { Icon(Icons.Default.Subtitles, "字幕", tint = Color.White) }
                            IconButton(onClick = { setFullScreen(false); controlsVisible = true }) { Icon(Icons.Default.FullscreenExit, "退出全屏", tint = Color.White) }
                        }
                    }
                }
                if (trackDialog) TrackPickerDialog(player.currentTracks, selectedTrackType, onDismiss = { trackDialog = false }, onSelect = { group, index, type ->
                    if (index == null) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, true).build()
                    else player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, false)
                        .setOverrideForType(TrackSelectionOverride(group!!, index)).build()
                    trackDialog = false
                })
                if (vipPrompt) AlertDialog(
                    onDismissRequest = { vipPrompt = false },
                    title = { Text(if (vipPromptIsVip) "需要会员" else "暂时无法内置播放") },
                    text = {
                        Text(if (vipPromptIsVip) "该剧集需要视频网站会员权限，当前不能通过内置播放器播放。"
                        else "站点未公开提供可供内置播放器使用的媒体地址，暂时无法播放。")
                    },
                    confirmButton = { TextButton(onClick = { vipPrompt = false }) { Text("知道了") } }
                )
                tick.hashCode()
            }
        }
    }

    private fun setFullScreen(value: Boolean) {
        if (fullScreen == value) return
        fullScreen = value
        if (value) {
            originalOrientation = requestedOrientation
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        } else {
            requestedOrientation = originalOrientation
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    private fun playAdjacent(offset: Int) {
        val rows = NetworkLibrary.playlist(this)
        val currentUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val current = rows.indexOfFirst { it.url == currentUrl }
        val next = rows.getOrNull(current + offset) ?: return
        val intent = android.content.Intent(this, NetworkPlayerActivity::class.java)
            .putExtra(EXTRA_URL, next.url).putExtra(EXTRA_TITLE, next.title).putExtra(EXTRA_SITE, next.siteName)
            .putExtra(EXTRA_POSTER, next.poster).putExtra(EXTRA_POSITION, next.positionMs)
        startActivity(intent)
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) { outState.putLong("position", exoPlayer?.currentPosition ?: 0L); super.onSaveInstanceState(outState) }
    override fun onPause() { exoPlayer?.pause(); super.onPause() }
    override fun onDestroy() { exoPlayer?.let { NetworkLibrary.updateProgress(this, trackedMediaUrl, it.currentPosition, it.duration.coerceAtLeast(0)); it.release() }; exoPlayer = null; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); super.onDestroy() }

    companion object {
        const val EXTRA_URL = "network-media-url"
        const val EXTRA_TITLE = "network-media-title"
        const val EXTRA_SITE = "network-media-site"
        const val EXTRA_COOKIE = "network-media-cookie"
        const val EXTRA_USER_AGENT = "network-media-user-agent"
        const val EXTRA_REFERER = "network-media-referer"
        const val EXTRA_POSTER = "network-media-poster"
        const val EXTRA_POSITION = "network-media-position"
        const val EXTRA_LOCAL = "network-media-local"
        const val EXTRA_TEST_HOLD = "network-media-test-hold"
        const val EXTRA_SITE_ID = "network-media-site-id"
        const val EXTRA_EPISODES = "network-media-episodes"
        const val EXTRA_CURRENT_EPISODE_ID = "network-media-current-episode-id"
    }
}

@Composable
private fun TrackPickerDialog(tracks: Tracks, type: Int, onDismiss: () -> Unit, onSelect: (androidx.media3.common.TrackGroup?, Int?, Int) -> Unit) {
    val rows = buildList {
        tracks.groups.forEach { group ->
            if (group.type != type) return@forEach
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val label = format.label ?: format.language ?: if (type == C.TRACK_TYPE_AUDIO) "音轨 ${i + 1}" else "字幕 ${i + 1}"
                add(Triple(group.mediaTrackGroup, i, label))
            }
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (type == C.TRACK_TYPE_AUDIO) "选择音轨" else "选择字幕") },
        text = { Column {
            TextButton(onClick = { onSelect(null, null, type) }) { Text(if (type == C.TRACK_TYPE_TEXT) "关闭字幕" else "自动选择") }
            rows.forEach { (group, index, label) -> TextButton(onClick = { onSelect(group, index, type) }) { Text(label) } }
            if (rows.isEmpty()) Text("当前视频没有可用轨道")
        } }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}

private fun formatTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0) / 1000)
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%02d:%02d".format(seconds / 60, seconds % 60)
}
