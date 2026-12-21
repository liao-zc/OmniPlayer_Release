package com.omniplayer.live

import com.omniplayer.live.model.*
import com.omniplayer.core.*
import com.omniplayer.live.source.IptvConnectionProbe
import com.omniplayer.live.source.IptvMediaMimeType
import com.omniplayer.live.source.IptvProgramGuideRepository
import com.omniplayer.live.source.IptvProgrammeInfo
import com.omniplayer.live.source.IptvM3uParser
import com.omniplayer.live.source.formatProgrammeTime
import com.omniplayer.live.channels.IptvChannelLogo
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.media3.common.MediaItem
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import com.omniplayer.core.media.PlayerGestureLayer



fun measureConnection(url: String): String = runCatching {
    val result = IptvConnectionProbe.probe(url)
    if (result.statusCode in 200..399) "连接响应：${result.elapsedMs} ms" else "连接失败：HTTP ${result.statusCode}"
}.getOrElse { "连接失败：${it.localizedMessage ?: "网络不可达"}" }

class IptvPlayerActivity : ComponentActivity() {
    private var pipMode by mutableStateOf(false)
    private var appPlaybackVolume = 1f

    private fun applyFullScreen(enabled: Boolean) {
        val decor = window.decorView
        decor.systemUiVisibility = if (enabled) (
            android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            ) else 0
        requestedOrientation = if (enabled) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !pipMode && requestedOrientation == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
            applyFullScreen(true)
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipMode = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = IptvChannel(
            intent.getStringExtra("channel-name").orEmpty(), intent.getStringExtra("channel-url").orEmpty(),
            intent.getStringExtra("group").orEmpty(), intent.getStringExtra("channel-logo").orEmpty(),
            intent.getStringExtra("channel-id").orEmpty(),
            legacyId = intent.getStringExtra("channel-legacy-id").orEmpty(),
            streamMimeType = intent.getStringExtra("channel-mime-type").orEmpty(),
            hasVideo = intent.getStringExtra("channel-has-video")?.toBooleanStrictOrNull(),
            hasAudio = intent.getStringExtra("channel-has-audio")?.toBooleanStrictOrNull()
        )
        setContent {
            AppTheme(colorScheme = darkColorScheme(primary = iptvTeal), harmonizeBrandColors = false) {
                var currentChannel by remember { mutableStateOf(IptvSession.channels.firstOrNull { it.id == initial.id } ?: initial) }
                val channelStreams = listOf(
                    IptvStreamAlternative(
                        currentChannel.url,
                        currentChannel.streamMimeType,
                        currentChannel.connectionTimeMs
                    )
                ) + currentChannel.alternateStreams
                val rememberedStreamUrl = IptvSession.selectedStreamByChannel[currentChannel.id]
                    ?.takeIf { saved -> channelStreams.any { it.url == saved } }
                    ?: currentChannel.url
                val initialStream = channelStreams.firstOrNull { it.url == rememberedStreamUrl } ?: channelStreams.first()
                var playbackUrl by remember(currentChannel.id) { mutableStateOf(initialStream.url) }
                var playbackMimeType by remember(currentChannel.id) { mutableStateOf(initialStream.mimeType) }
                val attemptedPlaybackUrls = remember(currentChannel.id) { mutableStateListOf(initialStream.url) }
                var player by remember { mutableStateOf<ExoPlayer?>(null) }
                var favorite by remember(currentChannel.id) { mutableStateOf(currentChannel.id in IptvStore.favorites(this@IptvPlayerActivity)) }
                var fullScreen by remember { mutableStateOf(false) }
                var playbackError by remember { mutableStateOf("") }
                var fallbackStatus by remember { mutableStateOf("") }
                var audioWarning by remember { mutableStateOf(false) }
                var retry by remember { mutableIntStateOf(0) }
                var buffering by remember { mutableStateOf(true) }
                var liveStream by remember { mutableStateOf(false) }
                var showChannels by remember { mutableStateOf(false) }
                var showLines by remember { mutableStateOf(false) }
                var fullScreenControls by remember { mutableStateOf(false) }
                var channelGroup by remember { mutableStateOf("全部") }
                var receiveSpeedBps by remember { mutableLongStateOf(0L) }
                var videoAspectRatio by remember { mutableFloatStateOf(16f / 9f) }
                var historyRecordedFor by remember { mutableStateOf("") }
                var programmes by remember { mutableStateOf<Map<String, IptvProgrammeInfo>>(emptyMap()) }
                val channelChoices = IptvSession.channels.ifEmpty { listOf(initial) }.distinctBy { it.id }
                val sourceUrl = intent.getStringExtra("source-url").orEmpty()
                var guideUrls by remember(sourceUrl) {
                    mutableStateOf(IptvStore.playlistEpgUrl(this@IptvPlayerActivity, sourceUrl).lines().filter(String::isNotBlank))
                }
                LaunchedEffect(sourceUrl) {
                    if (sourceUrl.isBlank() || guideUrls.isNotEmpty()) return@LaunchedEffect
                    val snapshot = withContext(Dispatchers.IO) {
                        IptvStore.cachedSubscriptionSnapshot(this@IptvPlayerActivity, sourceUrl)
                    }
                    val detected = snapshot?.let { IptvM3uParser.extractEpgUrls(it, sourceUrl) }.orEmpty()
                    if (detected.isNotEmpty()) {
                        IptvStore.savePlaylistEpgUrl(this@IptvPlayerActivity, sourceUrl, detected.joinToString("\n"))
                        guideUrls = detected
                    }
                }
                LaunchedEffect(guideUrls, channelChoices.map { it.id to (it.legacyId to it.name) }) {
                    if (guideUrls.isEmpty()) {
                        programmes = emptyMap()
                        return@LaunchedEffect
                    }
                    while (true) {
                        programmes = withContext(Dispatchers.IO) {
                            var loaded = emptyMap<String, IptvProgrammeInfo>()
                            for (url in guideUrls) {
                                try {
                                    loaded = IptvProgramGuideRepository.load(url, channelChoices)
                                    if (loaded.isNotEmpty()) break
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    continue
                                }
                            }
                            loaded
                        }
                        kotlinx.coroutines.delay(15 * 60 * 1000L)
                    }
                }
                var guideClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(programmes) {
                    if (programmes.isNotEmpty()) while (true) {
                        kotlinx.coroutines.delay(30_000L)
                        guideClock = System.currentTimeMillis()
                    }
                }
                val channelProgrammes = programmes[currentChannel.id]?.programmes.orEmpty()
                val currentProgrammeIndex = channelProgrammes.indexOfFirst { it.startsAt <= guideClock && it.endsAt > guideClock }
                val switchToNextStream = {
                    val next = channelStreams.firstOrNull { it.url !in attemptedPlaybackUrls }
                    if (next == null) {
                        false
                    } else {
                        attemptedPlaybackUrls.add(next.url)
                        playbackUrl = next.url
                        playbackMimeType = next.mimeType
                        playbackError = ""
                        fallbackStatus = "当前线路无法播放，正在尝试线路 ${channelStreams.indexOfFirst { it.url == next.url } + 1}/${channelStreams.size}"
                        buffering = true
                        true
                    }
                }
                val configuration = LocalConfiguration.current
                val landscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                val videoTop = if (landscape) 8.dp else 90.dp
                val videoHeight = if (landscape) (configuration.screenHeightDp * 0.48f).dp else
                    (configuration.screenWidthDp / 1.68f).coerceIn(236f, 300f).dp
                val videoControlsHeight = 56.dp
                val availableGuideHeight = (configuration.screenHeightDp - videoTop.value - videoHeight.value - videoControlsHeight.value - 8f - 72f).coerceAtLeast(0f)
                val guideStripHeight = if (!fullScreen && channelProgrammes.isNotEmpty()) minOf(112f, availableGuideHeight).dp else 0.dp
                val channelListTop = videoTop + videoHeight + videoControlsHeight + guideStripHeight + 8.dp
                val channelGroups = remember(channelChoices) { listOf("全部") + channelChoices.map { it.group.ifBlank { "其他" } }.distinct().sorted() }
                val filteredChannelChoices = remember(channelChoices, channelGroup) {
                    channelChoices.filter { channelGroup == "全部" || it.group.ifBlank { "其他" } == channelGroup }
                }

                fun goBack() {
                    if (fullScreen) {
                        fullScreen = false
                        applyFullScreen(false)
                    } else finish()
                }

                BackHandler { goBack() }
                DisposableEffect(currentChannel.id, playbackUrl, retry) {
                    if (playbackUrl.isBlank()) {
                        playbackError = "播放地址为空，请切换其他线路"
                        buffering = false
                        return@DisposableEffect onDispose { }
                    }
                    val http = DefaultHttpDataSource.Factory()
                        .setUserAgent("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36")
                        .setAllowCrossProtocolRedirects(true)
                        .setConnectTimeoutMs(com.omniplayer.core.media.MediaHttpTimeouts.CONNECT_TIMEOUT_MS)
                        .setReadTimeoutMs(com.omniplayer.core.media.MediaHttpTimeouts.READ_TIMEOUT_MS)
                    val requestUrl = playbackUrl
                    val exo = ExoPlayer.Builder(this@IptvPlayerActivity).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build()
                    exo.volume = appPlaybackVolume
                    var hasStartedPlaying = false
                    var recoveredLiveWindow = false
                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .build()
                    exo.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                            .build(),
                        true
                    )
                    val listener = object : Player.Listener {
                        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                            if (player !== exo || playbackUrl != requestUrl) return
                            val hasSelectedAudio = tracks.groups.any { group ->
                                group.type == C.TRACK_TYPE_AUDIO && group.isSelected
                            }
                            val hasSelectedVideo = tracks.groups.any { group ->
                                group.type == C.TRACK_TYPE_VIDEO && group.isSelected
                            }
                            audioWarning = hasSelectedVideo && !hasSelectedAudio && exo.playbackState == Player.STATE_READY
                        }
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            if (player === exo && playbackUrl == requestUrl && isPlaying) hasStartedPlaying = true
                        }
                        override fun onPlayerError(error: PlaybackException) {
                            if (player !== exo || playbackUrl != requestUrl) return
                            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && !recoveredLiveWindow) {
                                recoveredLiveWindow = true
                                exo.seekToDefaultPosition()
                                exo.prepare()
                                return
                            }
                            if ((!hasStartedPlaying || exo.isCurrentMediaItemLive) && switchToNextStream()) return
                            playbackError = if (hasStartedPlaying) "当前线路播放中断" else error.localizedMessage ?: "频道流无法播放"
                            fallbackStatus = ""
                            buffering = false
                        }
                        override fun onPlaybackStateChanged(state: Int) {
                            if (player !== exo || playbackUrl != requestUrl) return
                            buffering = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                            liveStream = exo.isCurrentMediaItemLive
                            if (state == Player.STATE_READY) {
                                playbackError = ""
                                fallbackStatus = ""
                                val hasAudio = exo.currentTracks.groups.any { group ->
                                    group.type == C.TRACK_TYPE_AUDIO && group.isSelected
                                }
                                val hasVideo = exo.currentTracks.groups.any { group ->
                                    group.type == C.TRACK_TYPE_VIDEO && group.isSelected
                                }
                                audioWarning = hasVideo && !hasAudio
                                if (historyRecordedFor != currentChannel.id) {
                                    IptvStore.recordWatch(this@IptvPlayerActivity, currentChannel)
                                    historyRecordedFor = currentChannel.id
                                }
                            }
                            if (state == Player.STATE_ENDED) {
                                if ((!hasStartedPlaying || exo.isCurrentMediaItemLive) && switchToNextStream()) return
                                playbackError = "播放源已结束${exo.duration.takeIf { it > 0 }?.let { "（${it / 1000} 秒）" }.orEmpty()}。该地址可能是短片或失效的直播流，请重试或切换同台其他线路。"
                                buffering = false
                            }
                        }
                    }
                    val analyticsListener = object : AnalyticsListener {
                        override fun onBandwidthEstimate(
                            eventTime: AnalyticsListener.EventTime,
                            totalLoadTimeMs: Int,
                            totalBytesTransferred: Long,
                            bitrateEstimate: Long
                        ) {
                            if (totalLoadTimeMs > 0) {
                                receiveSpeedBps = totalBytesTransferred * 1000L / totalLoadTimeMs
                            }
                        }
                    }
                    exo.addListener(listener)
                    exo.addAnalyticsListener(analyticsListener)
                    player = exo
                    playbackError = ""; audioWarning = false; buffering = true; liveStream = false; receiveSpeedBps = 0L
                    val item = MediaItem.Builder().setUri(requestUrl).apply {
                        val detectedMimeType = IptvMediaMimeType.forPlayback(requestUrl, playbackMimeType)
                        if (detectedMimeType.isNotBlank()) setMimeType(detectedMimeType)
                        if (detectedMimeType == MimeTypes.APPLICATION_M3U8 || detectedMimeType == "application/x-mpegURL") {
                            setLiveConfiguration(androidx.media3.common.MediaItem.LiveConfiguration.Builder()
                                .setTargetOffsetMs(6_000).setMinOffsetMs(3_000).setMaxOffsetMs(20_000).build())
                        }
                    }.build()
                    exo.setMediaItem(item); exo.prepare(); exo.playWhenReady = true
                    onDispose { exo.removeListener(listener); exo.removeAnalyticsListener(analyticsListener); exo.release(); if (player === exo) player = null }
                }
                LaunchedEffect(fullScreen) { applyFullScreen(fullScreen) }
                Box(Modifier.fillMaxSize().background(if (fullScreen) Color.Black else DisplaySettings.background(this@IptvPlayerActivity))) {
                    BoxWithConstraints(modifier = if (fullScreen) Modifier.fillMaxSize().align(Alignment.Center) else Modifier
                        .padding(top = videoTop).fillMaxWidth().height(videoHeight + videoControlsHeight).align(Alignment.TopCenter)
                        .shadow(6.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).background(Color(0xFF202124))) {
                        val mediaHeight = if (fullScreen) maxHeight.value else videoHeight.value
                        val fitted = LiveVideoLayoutPolicy.fit(maxWidth.value, mediaHeight, videoAspectRatio)
                        val videoOffset = if (fullScreen) 0.dp else (mediaHeight - fitted.height).coerceAtLeast(0f).dp
                        val videoBounds = if (!fullScreen && !landscape) {
                            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(mediaHeight.dp)
                        } else {
                            Modifier.align(if (fullScreen) Alignment.Center else Alignment.TopCenter)
                                .offset(y = videoOffset).width(fitted.width.dp).height(fitted.height.dp)
                        }
                        Box(videoBounds) {
                        val activePlayer = player
                        val playerView: @Composable () -> Unit = {
                            AndroidView(factory = { context ->
                                (android.view.LayoutInflater.from(context)
                                    .inflate(R.layout.live_player_view, null, false) as PlayerView).apply {
                                    findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
                                        ?.setAspectRatioListener { ratio, _, _ -> if (ratio.isFinite() && ratio in .5f..3.5f) videoAspectRatio = ratio }
                                }
                            }, update = { view ->
                                view.setResizeMode(if (!landscape && !fullScreen) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT)
                                view.player = activePlayer
                            }, modifier = Modifier.fillMaxSize())
                        }
                        if (activePlayer != null) {
                            PlayerGestureLayer(
                                player = activePlayer,
                                modifier = Modifier.fillMaxSize(),
                                onInteraction = { if (fullScreen) fullScreenControls = true },
                                onTap = {
                                    fullScreenControls = !fullScreenControls
                                    activePlayer.playWhenReady = !activePlayer.playWhenReady
                                },
                                onVolumeChange = { value -> appPlaybackVolume = value.coerceIn(0f, 1f); activePlayer.volume = appPlaybackVolume },
                                volumeProvider = { activePlayer.volume },
                                gestureExclusionBottom = if (fullScreen) 64.dp else 0.dp
                            ) { playerView() }
                        } else playerView()

                        }
if (!pipMode && (!fullScreen || fullScreenControls)) Row(Modifier.align(Alignment.BottomCenter).then(
                            if (fullScreen) Modifier.padding(bottom = 8.dp) else Modifier
                        ).fillMaxWidth().then(if (fullScreen) Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp, max = 58.dp).shadow(6.dp, RoundedCornerShape(12.dp)).background(Color(0xB8202124), RoundedCornerShape(12.dp)) else Modifier.height(videoControlsHeight).background(Color(0xFF202124), RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp))).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = ::goBack, modifier = Modifier.size(40.dp)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回", tint = Color.White) }
                            Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                                Text(currentChannel.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    if (liveStream) {
                                        Text("直播", color = Color.White, style = MaterialTheme.typography.labelSmall)
                                        Text("·", color = Color.White.copy(alpha = .72f), style = MaterialTheme.typography.labelSmall)
                                        Text("${formatNetworkSpeed(receiveSpeedBps)}", color = when {
                                            receiveSpeedBps >= 1_000_000L -> Color(0xFF69E38C)
                                            receiveSpeedBps >= 250_000L -> Color(0xFFFFC857)
                                            else -> Color(0xFFFF6B6B)
                                        }, style = MaterialTheme.typography.labelSmall)
                                    }
                                    val lineIndex = channelStreams.indexOfFirst { it.url == playbackUrl }.coerceAtLeast(0)
                                    val lineLabel = "线路${lineIndex + 1} · ${playbackTimeLabel(channelStreams[lineIndex].connectionTimeMs)}"
                                    if (channelStreams.size > 1) TextButton(
                                        onClick = { showLines = true },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                        modifier = Modifier.height(24.dp)
                                    ) {
                                        Text("$lineLabel ▾", color = Color.White, style = MaterialTheme.typography.labelSmall)
                                    } else Text(lineLabel, color = Color.White, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            IconButton(onClick = { showChannels = true }, modifier = Modifier.size(40.dp), enabled = channelChoices.size > 1) {
                                Icon(Icons.Default.List, "切换频道", tint = Color.White)
                            }
                            IconButton(onClick = { IptvStore.setFavorite(this@IptvPlayerActivity, currentChannel, !favorite); favorite = !favorite }, modifier = Modifier.size(40.dp)) {
                                Icon(if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "收藏", tint = if (favorite) Color.Red else Color.White)
                            }
                            IconButton(onClick = {
                                fullScreen = !fullScreen
                                fullScreenControls = false
                            }, modifier = Modifier.size(40.dp).semantics {
                                contentDescription = if (fullScreen) "退出全屏" else "全屏"
                            }) {
                                Icon(if (fullScreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, if (fullScreen) "退出全屏" else "全屏", tint = Color.White)
                            }
                        }
                    }
                    if (!fullScreen && guideStripHeight > 0.dp) {
                        val programmeListState = rememberLazyListState()
                        LaunchedEffect(currentChannel.id, channelProgrammes.size, currentProgrammeIndex) {
                            if (currentProgrammeIndex >= 0) programmeListState.animateScrollToItem(currentProgrammeIndex)
                        }
                        Column(
                            Modifier.align(Alignment.TopCenter)
                                .padding(top = videoTop + videoHeight + videoControlsHeight)
                                .fillMaxWidth()
                                .height(guideStripHeight)
                                .background(DisplaySettings.background(this@IptvPlayerActivity))
                        ) {
                            Text(
                                "节目单 · ${currentChannel.name}（${channelProgrammes.size} 条，横向滑动）",
                                Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 12.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            LazyRow(
                                state = programmeListState,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(channelProgrammes, key = { "${currentChannel.id}:${it.startsAt}" }) { programme ->
                                    val isCurrent = programme.startsAt <= guideClock && programme.endsAt > guideClock
                                    Card(
                                        modifier = Modifier.width(190.dp).fillMaxHeight(),
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.surface
                                        )
                                    ) {
                                        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.Center) {
                                            Text(
                                                "${formatProgrammeTime(programme.startsAt)}–${formatProgrammeTime(programme.endsAt)}${if (isCurrent) " · 正在播出" else ""}",
                                                color = Color.Black,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
                                            )
                                            Text(
                                                programme.title,
                                                color = Color.Black,
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (!fullScreen) Column(Modifier.align(Alignment.TopCenter).padding(top = channelListTop).fillMaxWidth().fillMaxHeight().background(DisplaySettings.background(this@IptvPlayerActivity))) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("频道列表 · ${channelChoices.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.Black)
                            Text("按分组快速切换", style = MaterialTheme.typography.bodyMedium, color = Color.Black)
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            channelGroups.forEach { item -> FilterChip(
                                selected = channelGroup == item,
                                onClick = { channelGroup = item },
                                label = { Text(item, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = Color.Transparent,
                                    labelColor = Color.Black,
                                    selectedContainerColor = Color(0xFFE5E7EB),
                                    selectedLabelColor = Color.Black
                                )
                            ) }
                        }
                        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(filteredChannelChoices, key = { it.id }) { item ->
                                var latency by remember(item.id) { mutableStateOf("连接耗时：测速中") }
                                LaunchedEffect(item.id) { latency = withContext(Dispatchers.IO) { measureConnection(item.url) } }
                                Card(Modifier.fillMaxWidth().clickable { currentChannel = item }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(12.dp)) {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        IptvChannelLogo(item.name, item.logo, Modifier.size(46.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.Black)
                                            Text(item.group, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = Color.Black)
                                            Text(latency, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                                color = if (latency.startsWith("连接失败：")) MaterialTheme.colorScheme.error else iptvTeal)
                                        }
                                        if (item.id == currentChannel.id) Text("播放中", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.Black)
                                    }
                                }
                            }
                        }
                    }
                    if (playbackError.isNotBlank()) Surface(Modifier.align(Alignment.Center).padding(28.dp), color = Color(0xEE202124), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("此频道暂时无法播放", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Text(playbackError, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                            Button(onClick = {
                                attemptedPlaybackUrls.clear()
                                attemptedPlaybackUrls.add(rememberedStreamUrl)
                                playbackUrl = rememberedStreamUrl
                                playbackMimeType = channelStreams.firstOrNull { it.url == rememberedStreamUrl }?.mimeType.orEmpty()
                                fallbackStatus = ""
                                retry++
                            }) { Text("重试") }
                        }
                    } else if (buffering) {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color.White)
                            if (fallbackStatus.isNotBlank()) Text(fallbackStatus, color = Color.White, modifier = Modifier.padding(top = 10.dp))
                        }
                    }
                    if (audioWarning && !buffering && playbackError.isBlank()) {
                        Surface(
                            Modifier.align(Alignment.TopCenter).padding(top = if (fullScreen) 18.dp else videoTop + 8.dp),
                            color = Color(0xDD202124),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("此线路未检测到音轨，画面仍可继续播放", color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                        }
                    }
                    if (showChannels) Dialog(
                        onDismissRequest = { showChannels = false },
                        properties = DialogProperties(usePlatformDefaultWidth = false)
                    ) {
                        Surface(
                            Modifier.widthIn(max = 500.dp).fillMaxWidth(0.92f)
                                .heightIn(min = 260.dp, max = (LocalConfiguration.current.screenHeightDp * 0.78f).dp),
                            color = MaterialTheme.colorScheme.surfaceVariant, contentColor = Color.Black,
                            shape = RoundedCornerShape(22.dp), shadowElevation = 18.dp
                        ) {
                            Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { showChannels = false }, modifier = Modifier.size(48.dp)) {
                                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回播放器", tint = Color.Black)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("选择频道", style = MaterialTheme.typography.titleLarge, color = Color.Black)
                                        Text("${filteredChannelChoices.size} 个频道 · ${channelGroup}", style = MaterialTheme.typography.bodySmall, color = Color.Black)
                                    }
                                }
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    channelGroups.forEach { item -> FilterChip(
                                        selected = channelGroup == item,
                                        onClick = { channelGroup = item },
                                        label = { Text(item, maxLines = 1) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = Color.Transparent,
                                            labelColor = Color.Black,
                                            selectedContainerColor = Color(0xFFE5E7EB),
                                            selectedLabelColor = Color.Black
                                        )
                                    ) }
                                }
                                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    items(filteredChannelChoices, key = { it.id }) { item ->
                                        TextButton(onClick = { currentChannel = item; showChannels = false }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), colors = ButtonDefaults.textButtonColors(contentColor = Color.Black)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                                                Text(if (item.id == currentChannel.id) "▶  ${item.name}" else item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (item.id == currentChannel.id) FontWeight.SemiBold else FontWeight.Normal, color = Color.Black)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (showLines) AlertDialog(
                        onDismissRequest = { showLines = false },
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        titleContentColor = Color(0xFF14202B),
                        textContentColor = Color(0xFF14202B),
                        title = { Text("${currentChannel.name} · 选择线路") },
                        text = {
                            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                                channelStreams.forEachIndexed { index, stream ->
                                    TextButton(
                                        onClick = {
                                            IptvSession.selectedStreamByChannel[currentChannel.id] = stream.url
                                            attemptedPlaybackUrls.clear()
                                            attemptedPlaybackUrls.add(stream.url)
                                            playbackUrl = stream.url
                                            playbackMimeType = stream.mimeType
                                            playbackError = ""
                                            fallbackStatus = ""
                                            buffering = true
                                            showLines = false
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(if (stream.url == playbackUrl) "✓ 线路${index + 1}" else "线路${index + 1}", modifier = Modifier.weight(1f), color = Color(0xFF14202B))
                                            Text(playbackTimeLabel(stream.connectionTimeMs), color = iptvTeal, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = { TextButton(onClick = { showLines = false }) { Text("完成") } }
                    )
                }
            }
        }
    }
}

private fun formatNetworkSpeed(bytesPerSecond: Long): String = when {
    bytesPerSecond >= 1_000_000L -> "${"%.1f".format(bytesPerSecond / 1_000_000.0)} MB/s"
    bytesPerSecond >= 1_000L -> "${"%.0f".format(bytesPerSecond / 1_000.0)} KB/s"
    bytesPerSecond > 0L -> "$bytesPerSecond B/s"
    else -> "测速中"
}

private fun playbackTimeLabel(connectionTimeMs: Long?): String =
    connectionTimeMs?.let { "${it} ms" } ?: "时间未知"

data class LiveVideoBounds(val width: Float, val height: Float)

object LiveVideoLayoutPolicy {
    fun fit(containerWidth: Float, containerHeight: Float, videoAspectRatio: Float): LiveVideoBounds {
        val ratio = videoAspectRatio.takeIf { it.isFinite() && it in .5f..3.5f } ?: (16f / 9f)
        val safeWidth = containerWidth.takeIf { it.isFinite() && it > 0f } ?: 0f
        val safeHeight = containerHeight.takeIf { it.isFinite() && it > 0f } ?: 0f
        val width = minOf(safeWidth, safeHeight * ratio)
        val height = if (width > 0f) width / ratio else 0f
        return LiveVideoBounds(width, height)
    }
}
