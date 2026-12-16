package com.omniplayer.live.source

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvRankedChannelCandidates
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.net.URL
import java.util.Locale

enum class IptvPlaybackOutcome {
    PLAYABLE,
    UNPLAYABLE,
    INCONCLUSIVE
}

data class IptvPlaybackReport(
    val confirmed: List<IptvChannel>,
    val pending: List<IptvChannel>,
    val testedChannels: Int
)

/** Confirms the same Media3 decode path used by the IPTV screen before a source is marked playable. */
object IptvPlaybackVerifier {
    private const val PLAYER_TIMEOUT_MS = 12_000L
    private const val POSITION_ADVANCE_WINDOW_MS = 2_500L
    private const val MAX_CONCURRENT_PLAYERS = 12
    private const val MAX_CONCURRENT_PLAYERS_PER_HOST = 2
    private const val MAX_PLAYBACK_ATTEMPTS_PER_CHANNEL = 3
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val playerSlots = Semaphore(MAX_CONCURRENT_PLAYERS)
    private val hostPlayerSlots = ConcurrentHashMap<String, Semaphore>()

    private data class Attempt(
        val outcome: IptvPlaybackOutcome,
        val hasAudio: Boolean? = null
    )

    suspend fun verify(
        context: Context,
        groups: List<IptvRankedChannelCandidates>,
        previous: List<IptvChannel>,
        onProgress: (checked: Int, total: Int) -> Unit
    ): IptvPlaybackReport = coroutineScope {
        if (groups.isEmpty()) {
            onProgress(0, 0)
            return@coroutineScope IptvPlaybackReport(emptyList(), emptyList(), 0)
        }

        val previousByName = previous.groupBy { normalize(it.name) }
        val attemptCache = ConcurrentHashMap<String, CompletableDeferred<Attempt>>()
        val failuresByHost = ConcurrentHashMap<String, AtomicInteger>()
        val openHostCircuits = ConcurrentHashMap.newKeySet<String>()
        val completed = AtomicInteger()
        val confirmed = ArrayList<IptvChannel>()
        val pending = ArrayList<IptvChannel>()
        val resultLock = Any()
        onProgress(0, groups.size)

        groups.map { group ->
            async(Dispatchers.IO) {
                var playable: IptvChannel? = null
                val inconclusive = ArrayList<IptvChannel>()
                val candidatesToTest = group.candidates.take(MAX_PLAYBACK_ATTEMPTS_PER_CHANNEL)
                val testedUrls = candidatesToTest.mapTo(HashSet()) { it.url.trim() }
                val untested = group.candidates.filterNot { it.url.trim() in testedUrls }
                for (candidate in candidatesToTest) {
                    val attempt = cachedAttempt(candidate, context, attemptCache, failuresByHost, openHostCircuits)
                    when (attempt.outcome) {
                        IptvPlaybackOutcome.PLAYABLE -> {
                            playable = candidate.copy(
                                hasVideo = true,
                                hasAudio = attempt.hasAudio,
                                playbackVerified = true
                            )
                            break
                        }
                        IptvPlaybackOutcome.INCONCLUSIVE -> inconclusive += candidate
                        IptvPlaybackOutcome.UNPLAYABLE -> Unit
                    }
                }

                if (playable != null) {
                    synchronized(resultLock) { confirmed += playable!! }
                } else if (inconclusive.isNotEmpty() || untested.isNotEmpty()) {
                    val pendingCandidates = inconclusive + untested
                    val oldUrl = previousByName[normalize(group.name)]
                        .orEmpty()
                        .firstOrNull { old -> pendingCandidates.any { it.url == old.url } }
                        ?.url
                    val fallback = pendingCandidates.firstOrNull { it.url == oldUrl } ?: pendingCandidates.first()
                    synchronized(resultLock) {
                        pending += fallback.copy(
                            hasVideo = null,
                            hasAudio = null,
                            playbackVerified = false
                        )
                    }
                }
                onProgress(completed.incrementAndGet(), groups.size)
            }
        }.awaitAll()

        IptvPlaybackReport(
            confirmed = confirmed,
            pending = pending,
            testedChannels = groups.size
        )
    }

    private suspend fun cachedAttempt(
        channel: IptvChannel,
        context: Context,
        cache: ConcurrentHashMap<String, CompletableDeferred<Attempt>>,
        failuresByHost: ConcurrentHashMap<String, AtomicInteger>,
        openHostCircuits: MutableSet<String>
    ): Attempt {
        val key = channel.url.trim()
        val candidate = CompletableDeferred<Attempt>()
        val existing = cache.putIfAbsent(key, candidate)
        if (existing != null) return existing.await()
        return try {
            val host = runCatching { URL(channel.url).host.lowercase(Locale.ROOT) }.getOrDefault(key)
            val attempt = if (host in openHostCircuits) {
                Attempt(IptvPlaybackOutcome.INCONCLUSIVE)
            } else {
                playerSlots.withPermit {
                    hostPlayerSlots.getOrPut(host) { Semaphore(MAX_CONCURRENT_PLAYERS_PER_HOST) }
                        .withPermit { validateOnce(context.applicationContext, channel) }
                }
            }
            when (attempt.outcome) {
                IptvPlaybackOutcome.PLAYABLE -> {
                    failuresByHost.remove(host)
                    openHostCircuits.remove(host)
                }
                IptvPlaybackOutcome.UNPLAYABLE -> failuresByHost.remove(host)
                IptvPlaybackOutcome.INCONCLUSIVE -> {
                    if (failuresByHost.getOrPut(host) { AtomicInteger() }.incrementAndGet() >= MAX_HOST_FAILURES) {
                        openHostCircuits.add(host)
                    }
                }
            }
            candidate.complete(attempt)
            attempt
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            candidate.cancel(cancelled)
            throw cancelled
        } catch (failure: Exception) {
            val attempt = Attempt(IptvPlaybackOutcome.INCONCLUSIVE)
            candidate.complete(attempt)
            attempt
        }
    }

    private suspend fun validateOnce(context: Context, channel: IptvChannel): Attempt =
        withContext(Dispatchers.Main.immediate) {
            val texture = runCatching { SurfaceTexture(0).apply { setDefaultBufferSize(16, 16) } }
                .getOrElse { return@withContext Attempt(IptvPlaybackOutcome.INCONCLUSIVE) }
            val surface = Surface(texture)
            val result = CompletableDeferred<Attempt>()
            var player: ExoPlayer? = null
            var firstFramePosition = 0L
            val audioRendered = AtomicBoolean(false)
            var frameCheck: kotlinx.coroutines.Job? = null
            val callbackScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)

            try {
                val http = DefaultHttpDataSource.Factory()
                    .setUserAgent(USER_AGENT)
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(10_000)
                    .setReadTimeoutMs(15_000)
                val exo = ExoPlayer.Builder(context)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(http))
                    .build()
                player = exo
                exo.setVideoSurface(surface)
                exo.volume = 1f
                exo.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    false
                )
                val listener = object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        if (result.isCompleted) return
                        firstFramePosition = exo.currentPosition
                        frameCheck?.cancel()
                        frameCheck = callbackScope.launch {
                            delay(POSITION_ADVANCE_WINDOW_MS)
                            if (exo.playbackState != Player.STATE_READY || exo.currentPosition <= firstFramePosition) {
                                result.complete(Attempt(IptvPlaybackOutcome.INCONCLUSIVE))
                            } else {
                                val selectedAudio = exo.currentTracks.groups.any { group ->
                                    group.type == C.TRACK_TYPE_AUDIO && group.isSelected
                                }
                                val hasAudio = selectedAudio && audioRendered.get()
                                result.complete(
                                    if (hasAudio) Attempt(IptvPlaybackOutcome.PLAYABLE, hasAudio = true)
                                    else Attempt(IptvPlaybackOutcome.INCONCLUSIVE)
                                )
                            }
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        result.complete(classify(error))
                    }
                }
                exo.addAnalyticsListener(object : AnalyticsListener {
                    override fun onAudioPositionAdvancing(
                        eventTime: AnalyticsListener.EventTime,
                        playoutStartSystemTimeMs: Long
                    ) {
                        audioRendered.set(true)
                    }
                })
                exo.addListener(listener)
                val mediaItem = MediaItem.Builder().setUri(channel.url).apply {
                    val mimeType = channel.streamMimeType.ifBlank {
                        if (channel.url.substringBefore('?').substringBefore('#').endsWith(".m3u8", true)) {
                            MimeTypes.APPLICATION_M3U8
                        } else ""
                    }
                    if (mimeType.isNotBlank()) setMimeType(mimeType)
                    if (mimeType == MimeTypes.APPLICATION_M3U8 || mimeType == "application/x-mpegURL") {
                        setLiveConfiguration(
                            MediaItem.LiveConfiguration.Builder()
                                .setTargetOffsetMs(3_000)
                                .setMinOffsetMs(1_000)
                                .setMaxOffsetMs(12_000)
                                .build()
                        )
                    }
                }.build()
                exo.setMediaItem(mediaItem)
                exo.prepare()
                exo.playWhenReady = true

                val attempt = withTimeoutOrNull(PLAYER_TIMEOUT_MS) { result.await() }
                    ?: Attempt(IptvPlaybackOutcome.INCONCLUSIVE)
                exo.removeListener(listener)
                attempt
            } catch (failure: Exception) {
                classify(failure)
            } finally {
                frameCheck?.cancel()
                callbackScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
                runCatching { player?.release() }
                runCatching { surface.release() }
                runCatching { texture.release() }
            }
        }

    private fun classify(failure: Throwable): Attempt {
        if (failure is PlaybackException) {
            if (failure.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                failure.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            ) return Attempt(IptvPlaybackOutcome.INCONCLUSIVE)
            var cause: Throwable? = failure
            while (cause != null) {
                if (cause is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                    val code = cause.responseCode
                    if (code == 408 || code == 429 || code >= 500) {
                        return Attempt(IptvPlaybackOutcome.INCONCLUSIVE)
                    }
                    return Attempt(IptvPlaybackOutcome.UNPLAYABLE)
                }
                cause = cause.cause
            }
            return Attempt(IptvPlaybackOutcome.UNPLAYABLE)
        }
        return Attempt(IptvPlaybackOutcome.INCONCLUSIVE)
    }

    private fun normalize(name: String): String = name.trim().lowercase(java.util.Locale.ROOT)

    private const val MAX_HOST_FAILURES = 3
}
