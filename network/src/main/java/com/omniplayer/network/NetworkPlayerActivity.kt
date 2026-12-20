package com.omniplayer.network

import com.omniplayer.network.model.*

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import org.json.JSONObject
import android.content.pm.ActivityInfo
import android.view.View
import android.view.WindowManager
import android.view.LayoutInflater
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.omniplayer.core.media.FloatingPlayback
import com.omniplayer.core.media.PlaybackCommands
import com.omniplayer.core.media.PlaybackLibraryEntry
import com.omniplayer.core.media.PlaybackLibraryGatewayRegistry
import com.omniplayer.core.media.PlaybackProgressGatewayRegistry
import com.omniplayer.core.media.MediaHttpTimeouts
import com.omniplayer.core.media.MediaNetworkDiagnostics
import com.omniplayer.core.media.PlaybackPositionGatewayRegistry
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadRequest
import com.omniplayer.core.media.PlayerControlButton
import com.omniplayer.core.media.PlayerControlsOverlay
import com.omniplayer.core.media.PlayerGestureLayer
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

private fun buildNetworkMediaItem(
    uri: Uri,
    sourceUrl: String,
    requestHeaders: Map<String, String>,
    mimeTypeOverride: String = "",
    drmConfiguration: NetworkDrmConfiguration? = null
): MediaItem =
    MediaItem.Builder().setUri(uri).apply {
        val mimeType = mimeTypeOverride.ifBlank { networkMediaMimeType(sourceUrl).orEmpty() }
        mimeType.takeIf(String::isNotBlank)?.let(::setMimeType)
        val drm = drmConfiguration?.takeIf { it.schemeUuid.isNotBlank() }?.let { config ->
            runCatching {
                MediaItem.DrmConfiguration.Builder(java.util.UUID.fromString(config.schemeUuid)).apply {
                    if (config.licenseUri.startsWith("https://", ignoreCase = true)) {
                        setLicenseUri(Uri.parse(config.licenseUri))
                        setForceDefaultLicenseUri(true)
                    }
                    setLicenseRequestHeaders(requestHeaders + config.requestHeaders)
                }.build()
            }.getOrNull()
        }
        if (drm != null) {
            setDrmConfiguration(drm)
        } else if (mimeType == androidx.media3.common.MimeTypes.APPLICATION_MPD ||
            mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8
        ) {
            setDrmConfiguration(
                MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID)
                    .setLicenseRequestHeaders(requestHeaders)
                    .build()
            )
        }
    }.build()

private fun buildNetworkMediaSource(
    factory: DefaultMediaSourceFactory,
    uri: Uri,
    sourceUrl: String,
    requestHeaders: Map<String, String>,
    mimeTypeOverride: String = "",
    drmConfiguration: NetworkDrmConfiguration? = null,
    secondaryAudioUrl: String = ""
): androidx.media3.exoplayer.source.MediaSource {
    val video = factory.createMediaSource(
        buildNetworkMediaItem(uri, sourceUrl, requestHeaders, mimeTypeOverride, drmConfiguration)
    )
    if (!secondaryAudioUrl.startsWith("https://", true)) return video
    val audioItem = MediaItem.Builder()
        .setUri(Uri.parse(secondaryAudioUrl))
        .setMimeType(androidx.media3.common.MimeTypes.AUDIO_MP4)
        .build()
    val audio = factory.createMediaSource(audioItem)
    return MergingMediaSource(true, video, audio)
}

internal fun networkVideoFrameTimeoutMs(siteId: String, networkRoute: String = ""): Long = when {
    siteId == "wsyzy" -> WSYZY_VIDEO_FRAME_TIMEOUT_MS
    networkRoute.substringBefore(',').split('+').contains("wifi") -> WIFI_VIDEO_FRAME_TIMEOUT_MS
    else -> VIDEO_FRAME_TIMEOUT_MS
}

private const val VIDEO_FRAME_TIMEOUT_MS = 30_000L
private const val WIFI_VIDEO_FRAME_TIMEOUT_MS = 30_000L
private const val WSYZY_VIDEO_FRAME_TIMEOUT_MS = 45_000L
private const val PARSER_REFERER_RETRY_GRACE_MS = 3_000L
private const val PLAYBACK_RECONNECT_MESSAGE = "网络波动，正在从当前进度重新连接…"

/** Native Media3 player for explicitly linked public media. It never opens a site's embedded page or ad frame. */
class NetworkPlayerActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null
    private var appPlaybackVolume = 1f
    private var renderedVideoFrame by mutableStateOf(false)
    private var autoCacheFeature = "network"
    private var autoCacheId = ""
    private var autoCacheEnabled = false
    private var autoCacheRetained = false
    private var effectivePlaybackMs = 0L
    private var lastCacheSampleAt = 0L
    private var lastCacheSamplePosition = -1L
    private var trackedMediaUrl: String = ""
    private var cachedTimelineRanges by mutableStateOf<Map<String, List<Pair<Long, Long>>>>(emptyMap())
    private var playbackAttemptStartedAtElapsedMs = 0L
    private var resumeKeyUrl: String = ""
    private var parserRecoveryLaunched = false
    private var parserProviderRefererRetryAttempted = false
    private val parserRetryHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingParserRetry: Runnable? = null
    private var playbackGateMessage by mutableStateOf("")
    private var fullScreen by mutableStateOf(false)
    private var floating by mutableStateOf(false)
    private var pipRequested by mutableStateOf(false)
    private var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rawUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        var parserPending by mutableStateOf(intent.getBooleanExtra(EXTRA_PARSER_PENDING, false) && rawUrl.isBlank())
        renderedVideoFrame = false
        var playbackRequested by mutableStateOf(false)
        var mediaItemGeneration by mutableIntStateOf(0)
        val parserSessionId = intent.getLongExtra(EXTRA_PARSER_SESSION_ID, 0L)
        val resolutionMessage = intent.getStringExtra(EXTRA_RESOLUTION_MESSAGE).orEmpty()
        var resolutionTerminal by mutableStateOf(intent.getBooleanExtra(EXTRA_RESOLUTION_TERMINAL, false))
        playbackGateMessage = resolutionMessage.ifBlank {
            if (parserPending) NetworkParserUiState.message.value else ""
        }
        trackedMediaUrl = rawUrl
        playbackAttemptStartedAtElapsedMs = android.os.SystemClock.elapsedRealtime()
        resumeKeyUrl = intent.getStringExtra(EXTRA_PROGRESS_URL).orEmpty().ifBlank { rawUrl }
        val local = intent.getBooleanExtra(EXTRA_LOCAL, false)
        val offlineCacheTaskId = intent.getStringExtra(EXTRA_OFFLINE_CACHE_TASK_ID).orEmpty()
        val offlineCacheRoot = intent.getStringExtra(EXTRA_OFFLINE_CACHE_ROOT).orEmpty()
        autoCacheFeature = if (intent.getStringExtra(EXTRA_SITE_ID) == "movie-cms") "movie" else "network"
        autoCacheId = savedInstanceState?.getString("auto-cache-id") ?: autoCacheKey(rawUrl)
        autoCacheEnabled = rawUrl.isNotBlank() && !local && offlineCacheTaskId.isBlank()
        effectivePlaybackMs = savedInstanceState?.getLong("effective-playback-ms", 0L) ?: 0L
        autoCacheRetained = savedInstanceState?.getBoolean("auto-cache-retained")
            ?: File(File(com.omniplayer.core.FeatureDownloadDirectories.cacheDirectory(this, autoCacheFeature), "playback"), autoCacheId)
                .resolve(".retained").isFile
        if (!parserPending && !local && !rawUrl.startsWith("https://", true) && !rawUrl.startsWith("http://", true)) { finish(); return }
        val siteId = intent.getStringExtra(EXTRA_SITE_ID).orEmpty()
        val requestedPosition = intent.getLongExtra(EXTRA_POSITION, 0L)
        val rememberedPosition = if (siteId == "movie-cms") {
            PlaybackPositionGatewayRegistry.position(this, siteId, resumeKeyUrl)
        } else NetworkLibrary.history(this).firstOrNull { it.url == resumeKeyUrl || it.id == resumeKeyUrl }?.positionMs ?: 0L
        val initialPosition = savedInstanceState?.getLong("position")
            ?: requestedPosition.takeIf { it > 0L }
            ?: rememberedPosition
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "网络视频" }
        val siteName = intent.getStringExtra(EXTRA_SITE).orEmpty()
        var playbackSourceLabel by mutableStateOf(intent.getStringExtra(EXTRA_PARSE_SOURCE_LABEL).orEmpty())
        val seriesTitle = intent.getStringExtra(EXTRA_SERIES_TITLE).orEmpty().ifBlank { title }
        val episodes = NetworkEpisodeJson.decode(intent.getStringExtra(EXTRA_EPISODES))
        val initialEpisodeId = intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID).orEmpty()
        val uri = if (local && !rawUrl.startsWith("content://")) Uri.fromFile(File(rawUrl)) else Uri.parse(rawUrl)
        val headers = buildMap {
            put("User-Agent", intent.getStringExtra(EXTRA_USER_AGENT).orEmpty().ifBlank { "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36" })
            put("Accept", intent.getStringExtra(EXTRA_ACCEPT).orEmpty().ifBlank { "*/*" })
            put("Accept-Language", intent.getStringExtra(EXTRA_ACCEPT_LANGUAGE).orEmpty().ifBlank { "zh-CN,zh;q=0.9,en;q=0.8" })
            intent.getStringExtra(EXTRA_COOKIE)?.takeIf(String::isNotBlank)?.let { put("Cookie", it) }
            val referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()
            val playbackReferer = if (siteId == "bilibili") "https://www.bilibili.com/" else referer
            playbackReferer.takeIf(String::isNotBlank)?.let {
                put("Referer", it)
                runCatching { URL(it).let { url -> "${url.protocol}://${url.host}" } }
                    .getOrNull()?.let { origin -> put("Origin", origin) }
            }
            intent.getStringExtra(EXTRA_ORIGIN)?.takeIf(String::isNotBlank)?.let { put("Origin", it) }
            intent.getStringExtra(EXTRA_HTTP_HOST)?.takeIf(String::isNotBlank)?.let { put("Host", it) }
        }
        val requestHeaders = headers.toMutableMap()
        runCatching {
            JSONObject(intent.getStringExtra(EXTRA_HEADERS).orEmpty()).let { supplied ->
                supplied.keys().forEach { key -> supplied.optString(key).takeIf(String::isNotBlank)?.let { requestHeaders[key] = it } }
            }
        }.onFailure { error -> Log.w("NetworkPlayer", "Ignoring invalid request headers", error) }
        val defaultHttpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(MediaHttpTimeouts.CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(MediaHttpTimeouts.READ_TIMEOUT_MS)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(requestHeaders)
        val acceptanceProxyPort = System.getProperty("omni.search.testProxyPort")
            ?.toIntOrNull()
            ?.takeIf { it in 1..65535 }
        val okHttpDataSourceFactory = if (requestHeaders.containsKey("Host") || acceptanceProxyPort != null) {
            // Keep TLS verification on the DNS alias for signed CDN hosts.
            // The explicit proxy is acceptance-test-only for emulator egress.
            val client = OkHttpClient.Builder().apply {
                connectTimeout(MediaHttpTimeouts.CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
                readTimeout(MediaHttpTimeouts.READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
                writeTimeout(MediaHttpTimeouts.READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
                acceptanceProxyPort?.let { port ->
                    proxy(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", port)))
                }
            }.build()
            OkHttpDataSource.Factory(client)
                .setDefaultRequestProperties(requestHeaders)
        } else {
            null
        }
        val httpDataSourceFactory: DataSource.Factory = okHttpDataSourceFactory ?: defaultHttpDataSourceFactory
        val mediaDataSourceFactory = if (offlineCacheTaskId.isNotBlank()) {
            NetworkAdaptiveDownload.openPlaybackFactory(
                this,
                offlineCacheTaskId,
                offlineCacheRoot,
                if (intent.getStringExtra(EXTRA_SITE_ID) == "movie-cms") "movie" else "network"
            )
        } else if (autoCacheEnabled) {
            NetworkAdaptiveDownload.openAutoPlaybackFactory(
                this,
                autoCacheId,
                autoCacheFeature,
                DefaultDataSource.Factory(this, httpDataSourceFactory)
            )
        } else {
            DefaultDataSource.Factory(this, httpDataSourceFactory)
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(mediaDataSourceFactory)
        val player = ExoPlayer.Builder(this).setMediaSourceFactory(mediaSourceFactory).build()
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                val start = mediaLoadData.mediaStartTimeMs
                val end = mediaLoadData.mediaEndTimeMs
                if (start == C.TIME_UNSET || end == C.TIME_UNSET || end <= start) return
                val url = trackedMediaUrl
                if (url.isBlank() || !NetworkAdaptiveDownload.isAdaptiveUrl(url)) return
                val ranges = (cachedTimelineRanges[url].orEmpty() + (start to end)).sortedBy { it.first }
                val merged = mutableListOf<Pair<Long, Long>>()
                ranges.forEach { range ->
                    val last = merged.lastOrNull()
                    if (last != null && range.first <= last.second + 100L) {
                        merged[merged.lastIndex] = last.first to maxOf(last.second, range.second)
                    } else merged += range
                }
                val updatedRanges = linkedMapOf<String, List<Pair<Long, Long>>>().apply {
                    putAll(cachedTimelineRanges)
                    remove(url)
                    put(url, merged.takeLast(500))
                }
                while (updatedRanges.size > 8) updatedRanges.remove(updatedRanges.keys.first())
                cachedTimelineRanges = updatedRanges
            }
        })
        player.volume = appPlaybackVolume
        exoPlayer = player
        if (autoCacheEnabled) lifecycleScope.launch {
            while (!isDestroyed) {
                delay(500L)
                val active = exoPlayer ?: break
                val now = android.os.SystemClock.elapsedRealtime()
                val position = active.currentPosition
                if (renderedVideoFrame && active.isPlaying && lastCacheSamplePosition >= 0L && position > lastCacheSamplePosition) {
                    effectivePlaybackMs += (now - lastCacheSampleAt).coerceIn(0L, 1_000L)
                    if (!autoCacheRetained && com.omniplayer.core.AutoCachePolicy.shouldRetain(effectivePlaybackMs)) {
                        NetworkAdaptiveDownload.markAutoPlaybackRetained(this@NetworkPlayerActivity, autoCacheId, autoCacheFeature)
                        autoCacheRetained = true
                    }
                    lastCacheSampleAt = now
                    lastCacheSamplePosition = position
                } else if (renderedVideoFrame && active.isPlaying && position >= 0L) {
                    lastCacheSampleAt = now
                    lastCacheSamplePosition = position
                } else {
                    lastCacheSampleAt = 0L
                    lastCacheSamplePosition = -1L
                }
            }
        }
        player.addListener(object : Player.Listener {
            private var reconnectedGeneration = -1

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!local && trackedMediaUrl.isNotBlank()) {
                    Log.i(TAG, "playback-state host=${mediaHost(trackedMediaUrl)} state=$playbackState isPlaying=${player.isPlaying} video=${player.videoSize.width}x${player.videoSize.height}")
                }
            }

            override fun onRenderedFirstFrame() {
                renderedVideoFrame = true
                if (playbackGateMessage == PLAYBACK_RECONNECT_MESSAGE) playbackGateMessage = ""
                pendingParserRetry?.let(parserRetryHandler::removeCallbacks)
                pendingParserRetry = null
                if (!local) Log.i(TAG, "playback-first-frame host=${mediaHost(trackedMediaUrl)} network=${MediaNetworkDiagnostics.route(this@NetworkPlayerActivity)} elapsedMs=${android.os.SystemClock.elapsedRealtime() - playbackAttemptStartedAtElapsedMs}")
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (mediaItem != null) {
                    renderedVideoFrame = false
                    playbackAttemptStartedAtElapsedMs = android.os.SystemClock.elapsedRealtime()
                    mediaItemGeneration++
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playbackRequested = playWhenReady
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val responseCode = generateSequence(error.cause) { it.cause }
                    .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.responseCode
                val transientFailure = if (responseCode != null) {
                    com.omniplayer.core.media.MediaTransferRetry.isRetryableStatus(responseCode)
                } else com.omniplayer.core.media.MediaTransferRetry.isTransient(error)
                if (!local && offlineCacheTaskId.isBlank() && player.playWhenReady && transientFailure &&
                    reconnectedGeneration != mediaItemGeneration
                ) {
                    val generation = mediaItemGeneration
                    reconnectedGeneration = generation
                    playbackGateMessage = PLAYBACK_RECONNECT_MESSAGE
                    lifecycleScope.launch {
                        delay(1_500L)
                        if (mediaItemGeneration == generation && player.playerError === error) {
                            player.prepare()
                        }
                    }
                    return
                }
                if (!NetworkPlaybackFallbackPolicy.allowsParserFallback(siteId)) {
                    playbackGateMessage = "当前视频无法继续播放，请重试。"
                    return
                }
                val causeType = generateSequence(error.cause) { it.cause }
                    .firstOrNull()?.javaClass?.simpleName.orEmpty()
                Log.w(TAG, "playback-error host=${mediaHost(trackedMediaUrl)} network=${MediaNetworkDiagnostics.route(this@NetworkPlayerActivity)} code=${error.errorCodeName} response=$responseCode cause=$causeType state=${player.playbackState} video=${player.videoSize.width}x${player.videoSize.height}")
                val providerEpisodeUrl = intent.getStringExtra(EXTRA_PROVIDER_EPISODE_URL).orEmpty()
                    .ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
                if (!local && NetworkNormalVideoProcessor.shouldRetryWithOfficialEpisodeReferer(
                        responseCode = responseCode,
                        currentReferer = requestHeaders["Referer"].orEmpty(),
                        officialEpisodeReferer = providerEpisodeUrl,
                        alreadyRetried = parserProviderRefererRetryAttempted
                    )) {
                    parserProviderRefererRetryAttempted = true
                    requestHeaders["Referer"] = providerEpisodeUrl
                    runCatching { URL(providerEpisodeUrl).let { "${it.protocol}://${it.host}" } }
                        .getOrNull()?.let { requestHeaders["Origin"] = it }
                    defaultHttpDataSourceFactory.setDefaultRequestProperties(requestHeaders)
                    okHttpDataSourceFactory?.setDefaultRequestProperties(requestHeaders)
                    intent.putExtra(EXTRA_REFERER, providerEpisodeUrl)
                    playbackGateMessage = "解析地址拒绝当前来源，正在使用官方剧集页重新请求"
                    Log.i(TAG, "retrying rejected public media with official episode referer")
                    player.stop()
                    player.prepare()
                    player.playWhenReady = true
                    pendingParserRetry?.let(parserRetryHandler::removeCallbacks)
                    val retriedMediaUrl = trackedMediaUrl
                    pendingParserRetry = Runnable {
                        if (!isFinishing && trackedMediaUrl == retriedMediaUrl && !renderedVideoFrame &&
                            !parserRecoveryLaunched && player.videoSize.width == 0
                        ) {
                            playbackGateMessage = "解析地址更换来源后仍未显示画面，正在尝试下一解析线路"
                            launchNextParser()
                        }
                    }.also { parserRetryHandler.postDelayed(it, PARSER_REFERER_RETRY_GRACE_MS) }
                    return
                }
                if (!local && NetworkNormalVideoProcessor.shouldRetryParserAfterAccessFailure(
                        error,
                        intent.getStringArrayListExtra(EXTRA_FALLBACK_URLS).orEmpty()
                    )) {
                    launchNextParser()
                    if (parserRecoveryLaunched) return
                }
                if (!local && (!parserPending || NetworkParserUiState.result.value is ScriptExtractionResult.Video)) launchNextParser()
                if (!parserRecoveryLaunched) {
                    playbackGateMessage = "播放地址暂不可用。请重试，或返回剧集列表选择其他线路。"
                }
            }
        })
        if (!parserPending) {
            if (!local) {
                MediaNetworkDiagnostics.logStart(this, "playback", rawUrl)
            }
            val secondaryAudioUrl = intent.getStringExtra(EXTRA_SECONDARY_AUDIO_URL).orEmpty()
            if (secondaryAudioUrl.isNotBlank()) {
                player.setMediaSource(buildNetworkMediaSource(
                    mediaSourceFactory, uri, rawUrl, requestHeaders,
                    secondaryAudioUrl = secondaryAudioUrl
                ))
            } else {
                player.setMediaItem(buildNetworkMediaItem(uri, rawUrl, requestHeaders))
            }
            player.prepare()
            com.omniplayer.core.media.PlaybackCommands.seekTo(player, initialPosition)
            if (siteId != "movie-cms") NetworkLibrary.recordHistory(this, NetworkRecord(rawUrl, title, rawUrl, siteName, intent.getStringExtra(EXTRA_POSTER).orEmpty(), initialPosition))
        }
        player.playWhenReady = !parserPending && !intent.getBooleanExtra(EXTRA_TEST_HOLD, false)
        originalOrientation = requestedOrientation
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Compose receives explicit system-bar insets below; edge-to-edge lets
        // the fullscreen player reclaim the entire display when bars are hidden.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = false
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF19A89E), background = Color.Black, surface = Color(0xFF17191B))) {
                var controlsVisible by remember { mutableStateOf(true) }
                var controlsInteraction by remember { mutableIntStateOf(0) }
                var tick by remember { mutableIntStateOf(0) }
                var trackDialog by remember { mutableStateOf(false) }
                var trackOptionsDialog by remember { mutableStateOf(false) }
                var episodeListDialog by remember { mutableStateOf(false) }
                var parseSourceDialog by remember { mutableStateOf(false) }
                var selectedTrackType by remember { mutableIntStateOf(C.TRACK_TYPE_AUDIO) }
                var speed by remember { mutableFloatStateOf(1f) }
                var duration by remember { mutableLongStateOf(0L) }
                var position by remember { mutableLongStateOf(initialPosition) }
                var currentEpisodeId by remember { mutableStateOf(initialEpisodeId) }
                var currentTitle by remember { mutableStateOf(title) }
                var activeMediaUrl by remember { mutableStateOf(rawUrl) }
                var cachedMediaCoverage by remember(activeMediaUrl) {
                    mutableStateOf(NetworkAdaptiveDownload.CachedMediaCoverage(-1L, emptyList()))
                }
                LaunchedEffect(activeMediaUrl, offlineCacheTaskId, autoCacheEnabled) {
                    if (activeMediaUrl.isBlank() || (!autoCacheEnabled && offlineCacheTaskId.isBlank())) {
                        cachedMediaCoverage = NetworkAdaptiveDownload.CachedMediaCoverage(-1L, emptyList())
                        return@LaunchedEffect
                    }
                    while (true) {
                        cachedMediaCoverage = withContext(Dispatchers.IO) {
                            NetworkAdaptiveDownload.cachedMediaCoverage(
                                context = this@NetworkPlayerActivity,
                                id = offlineCacheTaskId.ifBlank { autoCacheId },
                                rootPath = offlineCacheRoot,
                                category = autoCacheFeature,
                                mediaUrl = activeMediaUrl,
                                autoPlayback = autoCacheEnabled
                            )
                        }
                        delay(1_000L)
                    }
                }
                fun showEmptyMedia(reason: String) {
                    Log.i(TAG, "empty-media session=$parserSessionId reason=$reason")
                    player.pause()
                    player.clearMediaItems()
                    activeMediaUrl = ""
                    trackedMediaUrl = ""
                    playbackGateMessage = reason
                    parserPending = true
                    resolutionTerminal = true
                    intent.putExtra(EXTRA_URL, "")
                        .putExtra(EXTRA_PARSER_PENDING, true)
                        .putExtra(EXTRA_RESOLUTION_TERMINAL, true)
                        .putExtra(EXTRA_RESOLUTION_MESSAGE, reason)
                }
                LaunchedEffect(playbackGateMessage, resolutionTerminal) {
                    Log.i(TAG, "gate-render session=$parserSessionId terminal=$resolutionTerminal message=$playbackGateMessage")
                }
                fun playResolvedMedia(media: ResolvedMedia.Direct, episode: NetworkEpisode? = null,
                                      scriptResult: ScriptExtractionResult.Video? = null) {
                    playbackSourceLabel = media.sourceName.takeIf(String::isNotBlank)?.let { name ->
                        NetworkParseSources.lineLabel((media.attemptNumber - 1).coerceAtLeast(0), name)
                    }.orEmpty()
                    val referer = media.headers["Referer"] ?: episode?.pageUrl.orEmpty()
                    requestHeaders.remove("Cookie")
                    requestHeaders.remove("Origin")
                    requestHeaders.remove("Referer")
                    requestHeaders.putAll(media.headers)
                    runCatching { URL(referer).let { "${it.protocol}://${it.host}" } }
                        .getOrNull()?.let { requestHeaders["Origin"] = it }
                    // Keep provider request context tied to the selected episode.
                    defaultHttpDataSourceFactory.setDefaultRequestProperties(requestHeaders)
                    okHttpDataSourceFactory?.setDefaultRequestProperties(requestHeaders)
                    val episodeTitle = episode?.let { NetworkEpisodeDisplay.title(seriesTitle, it, preferSelectedSeries = siteId == "wsyzy") } ?: currentTitle
                    val episodeId = episode?.id ?: currentEpisodeId
                    player.setMediaSource(buildNetworkMediaSource(
                        mediaSourceFactory, Uri.parse(media.url), media.url, requestHeaders,
                        media.mimeType, media.drmConfiguration, media.secondaryAudioUrl
                    ))
                    player.prepare()
                    player.playWhenReady = !intent.getBooleanExtra(EXTRA_TEST_HOLD, false)
                    currentEpisodeId = episodeId
                    currentTitle = episodeTitle
                    activeMediaUrl = media.url
                    trackedMediaUrl = media.url
                    position = 0L
                    duration = 0L
                    playbackGateMessage = ""
                    parserPending = false
                    resolutionTerminal = false
                    intent.putExtra(EXTRA_URL, media.url)
                        .putExtra(EXTRA_TITLE, episodeTitle)
                        .putExtra(EXTRA_REFERER, referer)
                        .putExtra(EXTRA_ORIGIN, media.headers["Origin"].orEmpty())
                        .putExtra(EXTRA_ACCEPT, media.headers["Accept"].orEmpty())
                        .putExtra(EXTRA_ACCEPT_LANGUAGE, media.headers["Accept-Language"].orEmpty())
                        .putExtra(EXTRA_USER_AGENT, media.headers["User-Agent"].orEmpty())
                        .putExtra(EXTRA_COOKIE, media.headers["Cookie"].orEmpty())
                        .putExtra(EXTRA_PARSER_PENDING, false)
                        .putExtra(EXTRA_RESOLUTION_TERMINAL, false)
                        .putExtra(EXTRA_RESOLUTION_MESSAGE, "")
                        .putExtra(EXTRA_FROM_FALLBACK_PAGE, scriptResult?.fromFallbackPage ?: false)
                        .putExtra(EXTRA_PARSE_SOURCE_ID, scriptResult?.sourceId ?: media.sourceId)
                        .putExtra(EXTRA_PARSE_SOURCE_NAME, scriptResult?.sourceName ?: media.sourceName)
                        .putExtra(EXTRA_PARSE_ATTEMPT, scriptResult?.attemptNumber ?: media.attemptNumber)
                        .putExtra(EXTRA_SECONDARY_AUDIO_URL, media.secondaryAudioUrl)
                    playbackSourceLabel = scriptResult?.sourceName?.takeIf(String::isNotBlank)?.let {
                        NetworkParseSources.lineLabel((scriptResult.attemptNumber - 1).coerceAtLeast(0), it)
                    } ?: media.sourceName.takeIf(String::isNotBlank)?.let {
                        NetworkParseSources.lineLabel((media.attemptNumber - 1).coerceAtLeast(0), it)
                    } ?: intent.getStringExtra(EXTRA_PARSE_SOURCE_LABEL).orEmpty()
                    episode?.let { intent.putExtra(EXTRA_PROVIDER_EPISODE_URL, it.pageUrl) }
                    val remainingPages = scriptResult?.remainingPages
                        ?: episode?.let { NetworkParseSources.fallbackWebPages(this@NetworkPlayerActivity, it.pageUrl, siteId) }
                    remainingPages?.let { intent.putStringArrayListExtra(EXTRA_FALLBACK_URLS, ArrayList(it)) }
                    if (siteId != "movie-cms") {
                        val record = NetworkRecord(episodeId.ifBlank { media.url }, episodeTitle, media.url,
                            siteName, intent.getStringExtra(EXTRA_POSTER).orEmpty())
                        NetworkLibrary.addToPlaylist(this@NetworkPlayerActivity, record)
                        NetworkLibrary.recordHistory(this@NetworkPlayerActivity, record)
                    }
                }
                LaunchedEffect(activeMediaUrl, parserPending, playbackRequested, mediaItemGeneration) {
                    if (local || !NetworkPlaybackFallbackPolicy.allowsParserFallback(siteId) || parserPending || activeMediaUrl.isBlank() || !playbackRequested || renderedVideoFrame) return@LaunchedEffect
                    val networkRoute = MediaNetworkDiagnostics.route(this@NetworkPlayerActivity)
                    delay(networkVideoFrameTimeoutMs(siteId, networkRoute))
                    if (renderedVideoFrame || parserRecoveryLaunched || player.playerError != null || !player.playWhenReady) return@LaunchedEffect
                    val audioWithoutVideo = player.isPlaying && player.videoSize.width == 0
                    Log.w(TAG, "playback-frame-timeout host=${mediaHost(activeMediaUrl)} network=$networkRoute state=${player.playbackState} isPlaying=${player.isPlaying} audioOnly=$audioWithoutVideo video=${player.videoSize.width}x${player.videoSize.height}")
                    player.pause()
                    playbackGateMessage = if (audioWithoutVideo) {
                        "当前解析地址只有声音、没有视频画面，正在尝试下一解析线路。"
                    } else {
                        "播放器未能及时显示视频画面，正在尝试下一解析线路。"
                    }
                    launchNextParser()
                }
                val parserStatus by NetworkParserUiState.message.collectAsState()
                val parserResult by NetworkParserUiState.result.collectAsState()
                val terminalParserMessage = (parserResult as? ScriptExtractionResult.Empty)
                    ?.takeIf { it.sessionId == parserSessionId }
                    ?.reason
                val rawPlaybackMessage = when {
                    resolutionTerminal -> terminalParserMessage ?: playbackGateMessage
                    terminalParserMessage != null -> terminalParserMessage
                    parserPending && parserResult == null -> parserStatus
                    else -> playbackGateMessage
                }
                val visiblePlaybackMessage = NetworkPlaybackMessagePolicy.concise(rawPlaybackMessage)
                var activeDownloadTask by remember(activeMediaUrl, currentEpisodeId) {
                    mutableStateOf<NetworkDownloadTask?>(null)
                }
                LaunchedEffect(activeMediaUrl, currentEpisodeId) {
                    val category = if (siteId == "movie-cms") "movie" else ""
                    val url = activeMediaUrl
                    val episodeId = currentEpisodeId
                    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        while (true) {
                            activeDownloadTask = withContext(Dispatchers.IO) {
                                NetworkDownloads.list(this@NetworkPlayerActivity).firstOrNull {
                                    it.category == category &&
                                        (it.url == url || it.refreshContext?.episodeId == episodeId)
                                }
                            }
                            delay(750L)
                        }
                    }
                }
                LaunchedEffect(activeDownloadTask?.id, activeDownloadTask?.path, activeDownloadTask?.status) {
                    val task = activeDownloadTask ?: return@LaunchedEffect
                    if (local || task.status != "completed" || task.path.startsWith("network-cache://")) return@LaunchedEffect
                    val uri = Uri.parse(task.path)
                    val fileReady = withContext(Dispatchers.IO) {
                        if (uri.scheme == "content") {
                            runCatching { contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
                        } else File(task.path).isFile
                    }
                    if (!fileReady) return@LaunchedEffect
                    val activePlayer = exoPlayer ?: return@LaunchedEffect
                    val positionMs = activePlayer.currentPosition.coerceAtLeast(0L)
                    val shouldResume = activePlayer.playWhenReady
                    activePlayer.setMediaItem(MediaItem.fromUri(uri), positionMs)
                    activePlayer.prepare()
                    activePlayer.playWhenReady = shouldResume
                }
                fun readVolumeFraction(): Float {
                    return exoPlayer?.volume ?: appPlaybackVolume
                }
                fun applyVolumeFraction(value: Float) {
                    appPlaybackVolume = value.coerceIn(0f, 1f)
                    exoPlayer?.volume = appPlaybackVolume
                }
                var episodeSwitching by remember { mutableStateOf(false) }
                LaunchedEffect(parserResult) {
                    if (!parserPending || resolutionTerminal) return@LaunchedEffect
                    val result = parserResult?.takeIf { it.sessionId == parserSessionId } ?: run {
                        Log.i(TAG, "parser-result-wait session=$parserSessionId result=${parserResult?.sessionId}")
                        return@LaunchedEffect
                    }
                    Log.i(TAG, "parser-result-received session=$parserSessionId result=${result::class.simpleName}")
                    when (val extractedMedia = NetworkMediaResolver.completeScriptExtraction(result)) {
                        is ResolvedMedia.Empty -> {
                            showEmptyMedia(extractedMedia.reason)
                        }
                        is ResolvedMedia.Direct -> {
                            playResolvedMedia(extractedMedia, scriptResult = result as ScriptExtractionResult.Video)
                        }
                    }
                }
                val playerScope = rememberCoroutineScope()
                fun selectEpisode(episode: NetworkEpisode, force: Boolean = false) {
                    if ((!force && episode.id == currentEpisodeId) || episodeSwitching) return
                    playerScope.launch {
                        episodeSwitching = true
                        if (trackedMediaUrl.isNotBlank()) {
                            if (siteId != "movie-cms") NetworkLibrary.updateProgress(this@NetworkPlayerActivity, trackedMediaUrl,
                                player.currentPosition, player.duration.coerceAtLeast(0))
                        }
                        showEmptyMedia("正在提取所选剧集的公开播放地址")
                        currentEpisodeId = episode.id
                        currentTitle = NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = siteId == "wsyzy")
                        intent.putExtra(EXTRA_CURRENT_EPISODE_ID, episode.id)
                        try {
                            val selectedSite = NetworkSites.load(this@NetworkPlayerActivity).firstOrNull { it.id == siteId }
                                ?: NetworkSites.defaults.firstOrNull { it.id == siteId }
                            if (selectedSite != null) {
                                startActivity(
                                    networkEpisodePlayerIntent(
                                        context = this@NetworkPlayerActivity,
                                        site = selectedSite,
                                        episode = episode,
                                        seriesTitle = seriesTitle,
                                        episodes = episodes,
                                        poster = intent.getStringExtra(EXTRA_POSTER).orEmpty(),
                                        selectedParserSourceId = NetworkParseSources.explicitlySelectedId(this@NetworkPlayerActivity).orEmpty(),
                                        testHold = intent.getBooleanExtra(EXTRA_TEST_HOLD, false),
                                    )
                                )
                                finish()
                                return@launch
                            }
                            val resolved = selectedSite?.let {
                                runCatching {
                                    withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        NetworkMediaResolver.resolve(this@NetworkPlayerActivity, it, episode, seriesTitle)
                                    }
                                }.getOrNull()
                            }
                            if (resolved is ResolvedMedia.Empty) {
                                showEmptyMedia(resolved.reason)
                            } else if (resolved == null) {
                                showEmptyMedia("未解析到可公开播放的媒体地址。请重试或返回剧集列表。")
                            } else if (resolved is ResolvedMedia.NeedsScript) {
                                playbackGateMessage = resolved.reason
                                player.pause()
                                startActivity(
                                    Intent(this@NetworkPlayerActivity, NetworkWebPlayerActivity::class.java)
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_URL, resolved.pageUrl)
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = siteId == "wsyzy"))
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_SERIES_TITLE, seriesTitle)
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_SITE, selectedSite.name)
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_SITE_ID, siteId)
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_REFERER, episode.pageUrl)
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, episode.pageUrl)
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_SELECTED_PARSE_SOURCE_ID, NetworkParseSources.explicitlySelectedId(this@NetworkPlayerActivity).orEmpty())
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_POSTER, intent.getStringExtra(EXTRA_POSTER).orEmpty())
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_EPISODES, NetworkEpisodeJson.encode(episodes))
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
                                        .putStringArrayListExtra(
                                            NetworkWebPlayerActivity.EXTRA_FALLBACK_URLS,
                                            ArrayList(NetworkParseSources.fallbackWebPages(this@NetworkPlayerActivity, episode.pageUrl, siteId))
                                        )
                                        .putExtra(NetworkWebPlayerActivity.EXTRA_TEST_HOLD, intent.getBooleanExtra(EXTRA_TEST_HOLD, false))
                                )
                                finish()
                            } else if (resolved is ResolvedMedia.Direct) {
                                playResolvedMedia(resolved, episode = episode)
                            }
                        } catch (error: Exception) {
                            showEmptyMedia(error.localizedMessage ?: "切换剧集失败，请重试或返回剧集列表")
                        } finally {
                            episodeSwitching = false
                        }
                    }
                }
                fun toggleDownload() {
                    val category = if (siteId == "movie-cms") "movie" else ""
                    val task = NetworkDownloads.list(this@NetworkPlayerActivity).firstOrNull {
                        it.category == category && (it.url == activeMediaUrl || it.refreshContext?.episodeId == currentEpisodeId)
                    }
                    if (task == null) {
                        val headers = requestHeaders.toMap()
                        if (siteId == "movie-cms") MediaDownloadGatewayRegistry.enqueue(
                            this@NetworkPlayerActivity,
                            MediaDownloadRequest(
                                currentEpisodeId.ifBlank { activeMediaUrl }, currentTitle, activeMediaUrl,
                                siteName, category, headers
                            )
                        ) else NetworkDownloads.enqueue(
                            this@NetworkPlayerActivity,
                            NetworkVideo(currentEpisodeId.ifBlank { activeMediaUrl }, currentTitle, activeMediaUrl,
                                intent.getStringExtra(EXTRA_POSTER).orEmpty(), mediaUrl = activeMediaUrl),
                            siteName,
                            headers,
                            refreshContext = episodes.firstOrNull { it.id == currentEpisodeId }?.let { episode ->
                                NetworkDownloadRefreshContext(siteId, episode.id, episode.title, episode.pageUrl, seriesTitle)
                            }
                        )
                    } else if (task.status != "completed") {
                        if (task.status in setOf("downloading", "queued")) NetworkDownloads.pause(this@NetworkPlayerActivity, task.id)
                        else NetworkDownloads.resume(this@NetworkPlayerActivity, task.id)
                    }
                    tick++
                }
                fun revealControls() {
                    controlsVisible = true
                    controlsInteraction++
                }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(500)
                        tick++
                        val active = exoPlayer ?: break
                        duration = active.duration.takeIf { it > 0 } ?: duration
                        position = active.currentPosition.coerceAtLeast(0)
                        if (!parserPending && activeMediaUrl.isNotBlank()) {
                            if (siteId != "movie-cms") {
                                NetworkLibrary.updateProgress(this@NetworkPlayerActivity, activeMediaUrl, position, duration)
                                NetworkLibrary.updateProgress(this@NetworkPlayerActivity, resumeKeyUrl, position, duration)
                            }
                            PlaybackProgressGatewayRegistry.update(this@NetworkPlayerActivity, siteId, resumeKeyUrl, position, duration)
                        }
                    }
                }
                LaunchedEffect(controlsVisible, player.isPlaying, fullScreen, floating, controlsInteraction) {
                    if (fullScreen && controlsVisible && com.omniplayer.core.media.PlaybackControlsPolicy.shouldAutoHideVideo(player.isPlaying, floating = floating)) {
                        delay(com.omniplayer.core.media.PlaybackControlsPolicy.VIDEO_AUTO_HIDE_DELAY_MS)
                        controlsVisible = false
                    }
                }
                BackHandler(enabled = fullScreen) { changeFullScreen(false); controlsVisible = true }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    Column(
                        Modifier.fillMaxSize().then(
                            if (fullScreen) Modifier else Modifier.windowInsetsPadding(WindowInsets.systemBars)
                        )
                    ) {
                        Box(
                            Modifier.fillMaxWidth().then(
                                if (fullScreen) Modifier.weight(1f)
                                else Modifier.height((LocalConfiguration.current.screenWidthDp * 9f / 16f).coerceAtLeast(190f).dp + 92.dp)
                            )
                        ) {
                            AndroidView(factory = { context ->
                                (LayoutInflater.from(context).inflate(R.layout.network_player_view, null, false) as PlayerView).apply {
                                    useController = false
                                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    // TextureView applies rotation metadata from the selected video format.
                                    this.player = player
                                }
                            }, update = { if (it.player !== player) it.player = player }, modifier = Modifier
                                .fillMaxWidth()
                                .height(if (fullScreen) LocalConfiguration.current.screenHeightDp.dp else (LocalConfiguration.current.screenWidthDp * 9f / 16f).coerceAtLeast(190f).dp)
                                .align(Alignment.TopCenter))
                            PlayerGestureLayer(
                                player = player,
                                modifier = Modifier.fillMaxSize(),
                                enabled = !floating,
                                onInteraction = { revealControls() },
                                onTogglePlay = { PlaybackCommands.toggle(player); revealControls() },
                                onSeekTo = { PlaybackCommands.seekTo(player, it) },
                                onVolumeChange = ::applyVolumeFraction,
                                volumeProvider = ::readVolumeFraction
                            ) {
                                PlayerControlsOverlay(
                                    player = player,
                                    title = currentTitle,
                                    visible = controlsVisible && !floating && !parserPending,
                                    fullscreen = fullScreen,
                                    onBack = if (!fullScreen) ({ finish() }) else null,
                                    onToggleFullscreen = { changeFullScreen(!fullScreen); revealControls() },
                                    onPrev = { playAdjacent(-1) },
                                    onNext = { playAdjacent(1) },
                                    onPlayPause = { PlaybackCommands.toggle(player); controlsVisible = true },
                                    onSeekTo = { PlaybackCommands.seekTo(player, it) },
                                    onUserInteraction = { revealControls() },
                                    speed = speed,
                                    onSpeedSelected = { speed = it; PlaybackCommands.setSpeed(player, it) },
                                    actionContent = {
                                        PlayerControlButton({ revealControls(); selectedTrackType = C.TRACK_TYPE_VIDEO; trackDialog = true },
                                            Icons.Default.HighQuality, "画质选择", Modifier.weight(1f))
                                        PlayerControlButton({ revealControls(); trackOptionsDialog = true },
                                            Icons.Default.Subtitles, "音轨和字幕选择", Modifier.weight(1f))
                                    },
                                    controlsContent = {
                                        PlayerControlButton({ revealControls(); episodeListDialog = true },
                                            Icons.Default.PlaylistPlay, "剧集列表", Modifier.weight(1f))
                                        val currentRecordId = currentEpisodeId.ifBlank { activeMediaUrl }
                                        val libraryEntry = PlaybackLibraryEntry(
                                            currentRecordId, currentTitle, activeMediaUrl, siteName,
                                            intent.getStringExtra(EXTRA_POSTER).orEmpty(), position, duration, requestHeaders
                                        )
                                        var isFavorite by remember(activeMediaUrl, siteId) {
                                            mutableStateOf(PlaybackLibraryGatewayRegistry.isFavorite(this@NetworkPlayerActivity, siteId, libraryEntry))
                                        }
                                        PlayerControlButton({
                                            revealControls()
                                            isFavorite = PlaybackLibraryGatewayRegistry.toggleFavorite(
                                                this@NetworkPlayerActivity, siteId, libraryEntry
                                            )
                                        }, if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                            if (isFavorite) "取消收藏" else "收藏", Modifier.weight(1f),
                                            if (isFavorite) Color(0xFFE53935) else Color.White)
                                        val downloadTask = activeDownloadTask
                                        val downloading = downloadTask?.status in setOf("downloading", "queued")
                                        PlayerControlButton({ revealControls(); toggleDownload() }, Icons.Default.Download,
                                            if (downloadTask == null) "下载" else if (downloadTask.status == "completed") "已完成" else if (downloading) "暂停下载" else "继续下载",
                                            Modifier.weight(1f), if (downloading) Color(0xFFE53935) else Color.White)
                                    },
                                    timelineOverlay = {
                                        val coverage = cachedMediaCoverage
                                        val timelineRanges = cachedTimelineRanges[activeMediaUrl].orEmpty()
                                        val offlineTaskComplete = offlineCacheTaskId.isNotBlank() &&
                                            activeDownloadTask?.id == offlineCacheTaskId &&
                                            activeDownloadTask?.status == "completed"
                                        Canvas(Modifier.fillMaxSize()) {
                                            if ((local || offlineTaskComplete) && duration > 0L) {
                                                val thickness = 4.dp.toPx()
                                                drawRect(Color.White, Offset(0f, (size.height - thickness) / 2f), Size(size.width, thickness))
                                                return@Canvas
                                            }
                                            if (timelineRanges.isNotEmpty() && duration > 0L) {
                                                val thickness = 4.dp.toPx()
                                                val top = (size.height - thickness) / 2f
                                                timelineRanges.forEach { (start, end) ->
                                                    val left = (size.width * start.toDouble() / duration).toFloat().coerceIn(0f, size.width)
                                                    val right = (size.width * end.toDouble() / duration).toFloat().coerceIn(left, size.width)
                                                    if (right > left) drawRect(Color.White, Offset(left, top), Size(right - left, thickness))
                                                }
                                                return@Canvas
                                            }
                                            val length = coverage.contentLength
                                            if (length <= 0L) return@Canvas
                                            val thickness = 4.dp.toPx()
                                            val top = (size.height - thickness) / 2f
                                            coverage.ranges.forEach { (start, end) ->
                                                val left = (size.width * start.toDouble() / length).toFloat().coerceIn(0f, size.width)
                                                val right = (size.width * end.toDouble() / length).toFloat().coerceIn(left, size.width)
                                                if (right > left) drawRect(Color.White, Offset(left, top), Size(right - left, thickness))
                                            }
                                        }
                                    }
                                )
                            }
                            if (visiblePlaybackMessage.isNotBlank()) key(parserSessionId, resolutionTerminal, visiblePlaybackMessage) {
                                Surface(
                                    modifier = Modifier.align(Alignment.Center).padding(10.dp),
                                    color = Color(0xCC1B1B1B),
                                    shape = MaterialTheme.shapes.medium
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        if (parserPending && !resolutionTerminal && parserResult == null) {
                                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.height(5.dp))
                                        }
                                        Text(
                                            visiblePlaybackMessage,
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.semantics {
                                                contentDescription = visiblePlaybackMessage
                                            }
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (parserPending && !resolutionTerminal) TextButton(onClick = {
                                                if (parserResult is ScriptExtractionResult.Video) {
                                                    player.prepare()
                                                    player.playWhenReady = true
                                                    playbackGateMessage = ""
                                                } else NetworkParserUiState.requestRetry()
                                            }) { Text("重试") }
                                            else if (resolutionTerminal && episodes.any { it.id == currentEpisodeId }) TextButton(onClick = {
                                                episodes.firstOrNull { it.id == currentEpisodeId }?.let { selectEpisode(it, force = true) }
                                            }) { Text("重试") }
                                            else if (player.playerError != null) TextButton(onClick = {
                                                player.prepare()
                                                player.playWhenReady = true
                                                playbackGateMessage = ""
                                            }) { Text("重试") }
                                            TextButton(onClick = { finish() }) { Text("返回") }
                                        }
                                    }
                                }
                            }
                        }
                        if (!fullScreen) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(siteName, color = Color.LightGray, maxLines = 1)
                                    if (playbackSourceLabel.isNotBlank()) Text(playbackSourceLabel,
                                        color = Color(0xFF9CA3AF), style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                val canChooseParser = !parserPending || siteId == "wsyzy"
                                if (canChooseParser && (episodes.isNotEmpty() || intent.getStringExtra(EXTRA_REFERER).orEmpty().isNotBlank())) {
                                    TextButton(onClick = { parseSourceDialog = true }) { Text("解析源") }
                                }
                                if (episodeSwitching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = Color(0xFF41D3C4)
                                    )
                                }
                            }
                            Text(currentTitle, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                            if (!parserPending && episodes.isNotEmpty()) {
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
                                            modifier = Modifier.clickable(enabled = !episodeSwitching) { selectEpisode(episode) }
                                        ) {
                                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = siteId == "wsyzy"), color = if (selected) Color.White else Color(0xFFE8EAED), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (trackOptionsDialog) AlertDialog(
                    onDismissRequest = { trackOptionsDialog = false },
                    title = { Text("音轨和字幕") },
                    confirmButton = {
                        Row {
                            TextButton(onClick = { selectedTrackType = C.TRACK_TYPE_AUDIO; trackOptionsDialog = false; trackDialog = true }) { Text("音轨") }
                            TextButton(onClick = { selectedTrackType = C.TRACK_TYPE_TEXT; trackOptionsDialog = false; trackDialog = true }) { Text("字幕") }
                        }
                    },
                    dismissButton = { TextButton(onClick = { trackOptionsDialog = false }) { Text("取消") } }
                )
                if (trackDialog) TrackPickerDialog(player.currentTracks, selectedTrackType, onDismiss = { trackDialog = false }, onSelect = { group, index, type ->
                    val parameters = player.trackSelectionParameters.buildUpon()
                    if (index == null && type == C.TRACK_TYPE_TEXT) {
                        parameters.setTrackTypeDisabled(type, true)
                    } else {
                        parameters.setTrackTypeDisabled(type, false).clearOverridesOfType(type)
                        if (index != null && group != null) parameters.setOverrideForType(TrackSelectionOverride(group, index))
                    }
                    player.trackSelectionParameters = parameters.build()
                    trackDialog = false
                })
                if (parseSourceDialog) {
                    val sources = NetworkParseSources.choicesForSite(
                        NetworkParseSources.enabled(this@NetworkPlayerActivity), siteId
                    )
                    AlertDialog(
                        onDismissRequest = { parseSourceDialog = false },
                        title = { Text("选择解析源") },
                        text = {
                            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                                TextButton(onClick = {
                                    parseSourceDialog = false
                                    NetworkParseSources.setAutomatic(this@NetworkPlayerActivity)
                                    episodes.firstOrNull { it.id == currentEpisodeId }?.let { selectEpisode(it, force = true) }
                                }, modifier = Modifier.fillMaxWidth()) { Text("自动解析（默认）") }
                                sources.forEachIndexed { index, source ->
                                    val label = NetworkParseSources.choiceLabel(siteId, index, source)
                                    TextButton(onClick = {
                                        parseSourceDialog = false
                                        NetworkParseSources.select(this@NetworkPlayerActivity, source.id)
                                        val episode = episodes.firstOrNull { it.id == currentEpisodeId }
                                            ?: episodes.firstOrNull()
                                        if (episode == null) {
                                            android.widget.Toast.makeText(this@NetworkPlayerActivity, "当前播放记录没有可用的剧集页面", android.widget.Toast.LENGTH_SHORT).show()
                                        } else if (source.kind == ParseKind.CLOUD) {
                                            selectEpisode(episode, force = true)
                                        } else {
                                            player.pause()
                                            startActivity(Intent(this@NetworkPlayerActivity, NetworkWebPlayerActivity::class.java)
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_URL, episode.pageUrl)
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, episode.pageUrl)
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = siteId == "wsyzy"))
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_SERIES_TITLE, seriesTitle)
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_SITE, siteName)
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_SITE_ID, siteId)
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_REFERER, episode.pageUrl)
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_POSTER, intent.getStringExtra(EXTRA_POSTER).orEmpty())
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_EPISODES, NetworkEpisodeJson.encode(episodes))
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
                                                .putExtra(NetworkWebPlayerActivity.EXTRA_SELECTED_PARSE_SOURCE_ID, NetworkParseSources.explicitlySelectedId(this@NetworkPlayerActivity).orEmpty())
                                                .putStringArrayListExtra(NetworkWebPlayerActivity.EXTRA_FALLBACK_URLS, ArrayList(NetworkParseSources.fallbackWebPages(this@NetworkPlayerActivity, episode.pageUrl, siteId))))
                                            finish()
                                        }
                                    }, modifier = Modifier.fillMaxWidth()) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                            }
                        },
                        confirmButton = { TextButton(onClick = { parseSourceDialog = false }) { Text("关闭") } }
                    )
                }
                if (episodeListDialog) AlertDialog(
                    onDismissRequest = { episodeListDialog = false },
                    title = { Text("剧集列表") },
                    text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        episodes.forEach { episode ->
                            TextButton(
                                onClick = {
                                    episodeListDialog = false
                                    selectEpisode(episode)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = siteId == "wsyzy"),
                                    color = if (episode.id == currentEpisodeId) Color(0xFF46D4C8) else Color.White,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    } },
                    confirmButton = { TextButton(onClick = { episodeListDialog = false }) { Text("关闭") } }
                )
                tick.hashCode()
            }
        }
    }

    private fun launchNextParser() {
        if (parserRecoveryLaunched || isFinishing || intent.getStringExtra(EXTRA_SITE_ID) == "movie-cms") return
        val episodeUrl = intent.getStringExtra(EXTRA_PROVIDER_EPISODE_URL).orEmpty()
            .ifBlank { intent.getStringExtra(EXTRA_REFERER).orEmpty() }
        if (!episodeUrl.startsWith("https://", true)) return
        val remainingPages = if (intent.hasExtra(EXTRA_FALLBACK_URLS)) {
            intent.getStringArrayListExtra(EXTRA_FALLBACK_URLS).orEmpty()
        } else NetworkParseSources.fallbackWebPages(this, episodeUrl, intent.getStringExtra(EXTRA_SITE_ID).orEmpty())
        val nextPage = remainingPages.firstOrNull() ?: return
        parserRecoveryLaunched = true
        startActivity(Intent(this, NetworkWebPlayerActivity::class.java)
            .putExtra(NetworkWebPlayerActivity.EXTRA_URL, nextPage)
            .putExtra(NetworkWebPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, episodeUrl)
            .putExtra(NetworkWebPlayerActivity.EXTRA_START_FALLBACK, true)
            .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, intent.getStringExtra(EXTRA_TITLE).orEmpty())
            .putExtra(NetworkWebPlayerActivity.EXTRA_SERIES_TITLE, intent.getStringExtra(EXTRA_SERIES_TITLE).orEmpty())
            .putExtra(NetworkWebPlayerActivity.EXTRA_SITE, intent.getStringExtra(EXTRA_SITE).orEmpty())
            .putExtra(NetworkWebPlayerActivity.EXTRA_SITE_ID, intent.getStringExtra(EXTRA_SITE_ID).orEmpty())
            .putExtra(NetworkWebPlayerActivity.EXTRA_POSTER, intent.getStringExtra(EXTRA_POSTER).orEmpty())
            .putExtra(NetworkWebPlayerActivity.EXTRA_REFERER, episodeUrl)
            .putExtra(NetworkWebPlayerActivity.EXTRA_EPISODES, intent.getStringExtra(EXTRA_EPISODES).orEmpty())
            .putExtra(NetworkWebPlayerActivity.EXTRA_CURRENT_EPISODE_ID, intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID).orEmpty())
            .putExtra(NetworkWebPlayerActivity.EXTRA_TEST_HOLD, intent.getBooleanExtra(EXTRA_TEST_HOLD, false))
            .putStringArrayListExtra(NetworkWebPlayerActivity.EXTRA_FALLBACK_URLS, ArrayList(remainingPages)))
        finish()
    }

    private fun changeFullScreen(value: Boolean) {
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
        val siteId = intent.getStringExtra(EXTRA_SITE_ID).orEmpty()
        val rows = PlaybackLibraryGatewayRegistry.playlist(this, siteId)
        val currentUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val current = rows.indexOfFirst { it.url == currentUrl }
        val next = rows.getOrNull(current + offset) ?: return
        val intent = android.content.Intent(this, NetworkPlayerActivity::class.java)
            .putExtra(EXTRA_URL, next.url).putExtra(EXTRA_TITLE, next.title).putExtra(EXTRA_SITE, next.sourceName)
            .putExtra(EXTRA_SITE_ID, siteId).putExtra(EXTRA_POSTER, next.poster).putExtra(EXTRA_POSITION, next.positionMs)
            .putExtra(EXTRA_HEADERS, JSONObject(next.headers).toString())
        startActivity(intent)
        finish()
    }

    private fun enterFloating() {
        if (floating || pipRequested) return
        pipRequested = true
        if (!FloatingPlayback.enter(this)) {
            pipRequested = false
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        floating = isInPictureInPictureMode
        pipRequested = false
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (exoPlayer?.playWhenReady == true && !isFinishing) enterFloating()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("position", exoPlayer?.currentPosition ?: 0L)
        outState.putString("auto-cache-id", autoCacheId)
        outState.putLong("effective-playback-ms", effectivePlaybackMs)
        outState.putBoolean("auto-cache-retained", autoCacheRetained)
        super.onSaveInstanceState(outState)
    }
    override fun onPause() { if (!floating && !pipRequested) exoPlayer?.pause(); super.onPause() }
    override fun onDestroy() {
        pendingParserRetry?.let(parserRetryHandler::removeCallbacks)
        pendingParserRetry = null
        exoPlayer?.let { player ->
            if (trackedMediaUrl.isNotBlank()) {
                if (intent.getStringExtra(EXTRA_SITE_ID) != "movie-cms") {
                    NetworkLibrary.updateProgress(this, trackedMediaUrl, player.currentPosition, player.duration.coerceAtLeast(0))
                    NetworkLibrary.updateProgress(this, resumeKeyUrl, player.currentPosition, player.duration.coerceAtLeast(0))
                } else {
                    PlaybackProgressGatewayRegistry.update(this, "movie-cms", resumeKeyUrl,
                        player.currentPosition, player.duration.coerceAtLeast(0))
                }
            }
            player.release()
        }
        exoPlayer = null
        intent.getStringExtra(EXTRA_OFFLINE_CACHE_TASK_ID)?.takeIf(String::isNotBlank)
            ?.let(NetworkAdaptiveDownload::release)
        if (autoCacheEnabled && !isChangingConfigurations && autoCacheId.isNotBlank()) {
            runCatching { NetworkAdaptiveDownload.finishAutoPlayback(this, autoCacheId, autoCacheFeature, autoCacheRetained) }
                .onFailure { Log.e(TAG, "Could not finalize playback cache", it) }
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "NetworkNativePlayer"

        private fun mediaHost(raw: String): String = runCatching { java.net.URI(raw).host.orEmpty() }.getOrDefault("")

        private fun autoCacheKey(url: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8)).take(16).joinToString("") { "%02x".format(it) }

        const val EXTRA_URL = "network-media-url"
        const val EXTRA_TITLE = "network-media-title"
        const val EXTRA_SERIES_TITLE = "network-media-series-title"
        const val EXTRA_SITE = "network-media-site"
        const val EXTRA_COOKIE = "network-media-cookie"
        const val EXTRA_ORIGIN = "network-media-origin"
        const val EXTRA_HTTP_HOST = "network-media-http-host"
        const val EXTRA_ACCEPT = "network-media-accept"
        const val EXTRA_ACCEPT_LANGUAGE = "network-media-accept-language"
        const val EXTRA_PARSE_SOURCE_ID = "network-parse-source-id"
        const val EXTRA_PARSE_SOURCE_NAME = "network-parse-source-name"
        const val EXTRA_PARSE_SOURCE_LABEL = "network-parse-source-label"
        const val EXTRA_PARSE_ATTEMPT = "network-parse-attempt"
        const val EXTRA_SECONDARY_AUDIO_URL = "network-secondary-audio-url"
        const val EXTRA_USER_AGENT = "network-media-user-agent"
        const val EXTRA_REFERER = "network-media-referer"
        const val EXTRA_POSTER = "network-media-poster"
        const val EXTRA_POSITION = "network-media-position"
        const val EXTRA_PROGRESS_URL = "network-media-progress-url"
        const val EXTRA_HEADERS = "network-media-headers"
        const val EXTRA_LOCAL = "network-media-local"
        const val EXTRA_TEST_HOLD = "network-media-test-hold"
        const val EXTRA_PARSER_PENDING = "network-player-parser-pending"
        const val EXTRA_PARSER_SESSION_ID = "network-player-parser-session-id"
        const val EXTRA_RESOLUTION_MESSAGE = "network-player-resolution-message"
        const val EXTRA_RESOLUTION_TERMINAL = "network-player-resolution-terminal"
        const val EXTRA_SITE_ID = "network-media-site-id"
        const val EXTRA_EPISODES = "network-media-episodes"
        const val EXTRA_CURRENT_EPISODE_ID = "network-media-current-episode-id"
        const val EXTRA_PROVIDER_EPISODE_URL = "network-media-provider-episode-url"
        const val EXTRA_FALLBACK_URLS = "network-media-fallback-urls"
        const val EXTRA_FROM_FALLBACK_PAGE = "network-media-from-fallback-page"
        const val EXTRA_OFFLINE_CACHE_TASK_ID = "network-media-offline-cache-task-id"
        const val EXTRA_OFFLINE_CACHE_ROOT = "network-media-offline-cache-root"
    }

}

@Composable
private fun TrackPickerDialog(tracks: Tracks, type: Int, onDismiss: () -> Unit, onSelect: (androidx.media3.common.TrackGroup?, Int?, Int) -> Unit) {
    val rows = buildList {
        tracks.groups.forEach { group ->
            if (group.type != type) return@forEach
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val defaultLabel = when (type) { C.TRACK_TYPE_AUDIO -> "\u97f3\u8f68"; C.TRACK_TYPE_TEXT -> "\u5b57\u5e55"; else -> "\u753b\u8d28" }
                val label = format.label ?: format.language ?: "$defaultLabel ${i + 1}"
                add(Triple(group.mediaTrackGroup, i, label))
            }
        }
    }
    val title = when (type) { C.TRACK_TYPE_AUDIO -> "\u9009\u62e9\u97f3\u8f68"; C.TRACK_TYPE_TEXT -> "\u9009\u62e9\u5b57\u5e55"; else -> "\u9009\u62e9\u753b\u8d28" }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { Column {
            TextButton(onClick = { onSelect(null, null, type) }) { Text(if (type == C.TRACK_TYPE_TEXT) "关闭字幕" else "自动选择") }
            rows.forEach { (group, index, label) -> TextButton(onClick = { onSelect(group, index, type) }) { Text(label) } }
            if (rows.isEmpty()) Text("当前视频没有可用轨道")
        } }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}
