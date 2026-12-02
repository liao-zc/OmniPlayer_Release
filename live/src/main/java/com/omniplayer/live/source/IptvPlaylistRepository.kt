package com.omniplayer.live

import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvRankedChannelCandidates
import com.omniplayer.live.source.IptvMediaProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
object IptvPlaylistRepository {
    private const val PROBE_CONCURRENCY = 96
    private const val PER_HOST_CONCURRENCY = 12
    private const val MAX_HLS_PLAYLIST_DEPTH = 3
    private const val MAX_HLS_VARIANTS_TO_PROBE = 2
    private const val PLAYLIST_MAX_BYTES = 64 * 1024
    private const val PROBE_CONNECT_TIMEOUT_MS = 5_000
    private const val PROBE_READ_TIMEOUT_MS = 5_000
    private const val PROBE_ATTEMPTS = 2
    private val probeDispatcher = Dispatchers.IO.limitedParallelism(PROBE_CONCURRENCY)
    private val blockingProbeExecutor = ThreadPoolExecutor(
        PROBE_CONCURRENCY,
        PROBE_CONCURRENCY,
        0L,
        TimeUnit.MILLISECONDS,
        SynchronousQueue(),
        ThreadFactory { task -> Thread(task, "iptv-source-probe").apply { isDaemon = true } }
    )
    private val hostStates = ConcurrentHashMap<String, HostProbeState>()
    private const val HOST_PROBE_TIMEOUT_MS = 15_000L

    private data class CandidateProbe(
        val channel: IptvChannel,
        val responseTimeMs: Long,
        val mediaConfirmed: Boolean = true
    )

    private data class FetchResult(
        val bytes: ByteArray,
        val contentType: String,
        val elapsedMs: Long
    )

    private data class CandidateResult(
        val channel: IptvChannel,
        val probe: CandidateProbe?,
        val networkUncertain: Boolean
    )

    private data class RankedCandidate(
        val channel: IptvChannel,
        val mediaConfirmed: Boolean,
        val responseTimeMs: Long?,
        val uncertain: Boolean
    )

    private class ProbeContext(@Volatile var networkUncertain: Boolean = false)

    private class HostProbeState {
        val semaphore = Semaphore(PER_HOST_CONCURRENCY)
        private val consecutiveFailures = AtomicInteger()
        @Volatile var circuitOpen = false
            private set

        fun record(result: CandidateResult) {
            if (result.probe != null) {
                consecutiveFailures.set(0)
            } else if (result.networkUncertain && consecutiveFailures.incrementAndGet() >= 3) {
                circuitOpen = true
            }
        }
    }

    suspend fun rankCandidatesForPlayback(
        candidates: List<IptvChannel>,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): List<IptvRankedChannelCandidates> = coroutineScope {
        if (candidates.isEmpty()) {
            onProgress(0, 0)
            return@coroutineScope emptyList()
        }

        val candidatesByUrl = candidates.groupBy { it.url.trim() }
        val uniqueCandidates = candidatesByUrl.values.map { it.first() }
        val totalWork = uniqueCandidates.size
        val completed = AtomicInteger()
        onProgress(0, totalWork)

        val results = uniqueCandidates.map { channel ->
            async(probeDispatcher) {
                val context = ProbeContext()
                try {
                    val hostState = hostState(channel.url)
                    val result = if (hostState.circuitOpen) {
                        CandidateResult(channel, null, networkUncertain = true)
                    } else {
                        hostState.semaphore.withPermit {
                            if (hostState.circuitOpen) {
                                CandidateResult(channel, null, networkUncertain = true)
                            } else {
                                inspectCandidateWithTimeout(channel, context)
                            }
                        }
                    }
                    hostState.record(result)
                    result
                } finally {
                    onProgress(completed.incrementAndGet(), totalWork)
                }
            }
        }.awaitAll()
        val ranked = buildList {
            results.forEach { result ->
                val originals = candidatesByUrl[result.channel.url.trim()].orEmpty()
                val probe = result.probe
                if (probe != null) {
                    originals.forEach { original ->
                        add(
                            RankedCandidate(
                                channel = original.copy(
                                    streamMimeType = probe.channel.streamMimeType,
                                    hasVideo = probe.channel.hasVideo,
                                    hasAudio = probe.channel.hasAudio,
                                    playbackVerified = false,
                                    networkMediaConfirmed = probe.mediaConfirmed
                                ),
                                mediaConfirmed = probe.mediaConfirmed,
                                responseTimeMs = probe.responseTimeMs,
                                uncertain = false
                            )
                        )
                    }
                } else if (result.networkUncertain) {
                    originals.forEach { original ->
                        add(
                            RankedCandidate(
                                channel = original.copy(
                                    streamMimeType = mediaMimeType(original.url, ""),
                                    hasVideo = null,
                                    hasAudio = null,
                                    playbackVerified = false,
                                    networkMediaConfirmed = false
                                ),
                                mediaConfirmed = false,
                                responseTimeMs = null,
                                uncertain = true
                            )
                        )
                    }
                }
            }
        }
        ranked.groupBy { it.channel.name.trim().lowercase(Locale.ROOT) }
            .map { (name, alternatives) ->
                IptvRankedChannelCandidates(
                    name = name,
                    candidates = alternatives
                        .sortedWith(
                            compareBy<RankedCandidate> {
                                when {
                                    it.uncertain -> 2
                                    it.mediaConfirmed -> 0
                                    else -> 1
                                }
                            }.thenBy { it.responseTimeMs ?: Long.MAX_VALUE }
                        )
                        .distinctBy { it.channel.url.trim() }
                        .map { it.channel }
                )
            }
    }

    /** Fast network ranking only. A candidate is not playable until Media3 confirms it. */
    suspend fun selectFastestNetworkCandidate(
        candidates: List<IptvChannel>,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): List<IptvChannel> = rankCandidatesForPlayback(candidates, onProgress)
        .mapNotNull { it.candidates.firstOrNull() }

    private fun inspectCandidateWithTimeout(channel: IptvChannel, context: ProbeContext): CandidateResult {
        val future = try {
            blockingProbeExecutor.submit<CandidateProbe?> { inspectCandidate(channel, context) }
        } catch (_: RejectedExecutionException) {
            context.networkUncertain = true
            return CandidateResult(channel, null, networkUncertain = true)
        }

        return try {
            CandidateResult(
                channel = channel,
                probe = future.get(HOST_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                networkUncertain = context.networkUncertain
            )
        } catch (_: TimeoutException) {
            future.cancel(true)
            context.networkUncertain = true
            CandidateResult(channel, null, networkUncertain = true)
        } catch (failure: java.util.concurrent.ExecutionException) {
            throw (failure.cause as? RuntimeException ?: IllegalStateException(failure.cause))
        } catch (_: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            throw kotlinx.coroutines.CancellationException("IPTV probe interrupted")
        }
    }

    private fun inspectCandidate(channel: IptvChannel, context: ProbeContext): CandidateProbe? {
        val startedAt = System.nanoTime()
        val first = fetch(
            channel.url,
            range = "bytes=0-${PLAYLIST_MAX_BYTES - 1}",
            limit = PLAYLIST_MAX_BYTES,
            context = context
        )
            ?: return null
        val firstText = first.bytes.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')

        if (firstText.startsWith("#EXTM3U", ignoreCase = true)) {
            return inspectHlsPlaylist(
                channel = channel,
                playlistText = firstText,
                playlistUrl = channel.url,
                elapsedMs = first.elapsedMs,
                depth = 0,
                masterVideo = null,
                masterAudio = null,
                context = context
            ) ?: CandidateProbe(
                channel = channel.copy(
                    streamMimeType = "application/x-mpegURL",
                    hasVideo = null,
                    hasAudio = null
                ),
                responseTimeMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L),
                mediaConfirmed = false
            )
        }

        val inspection = IptvMediaProbe.inspectMedia(first.bytes, first.contentType)
        if (inspection?.hasVideo == false) return null
        if (IptvMediaProbe.looksLikeErrorDocument(first.bytes)) return null
        val mediaConfirmed = inspection?.hasVideo == true || IptvMediaProbe.isPlausibleMedia(first.bytes)
        val opaqueBinaryCandidate = first.bytes.size >= 188 &&
            first.contentType.substringBefore(';').trim().lowercase(Locale.ROOT) in
            setOf("", "application/octet-stream", "binary/octet-stream")
        if (!mediaConfirmed && !opaqueBinaryCandidate && !hasSupportedMediaType(channel.url, first.contentType)) {
            return null
        }
        return CandidateProbe(
            channel = channel.copy(
                streamMimeType = inspection?.mimeType ?: mediaMimeType(channel.url, first.contentType),
                hasVideo = inspection?.hasVideo,
                hasAudio = inspection?.hasAudio
            ),
            responseTimeMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L),
            mediaConfirmed = mediaConfirmed,
        )
    }

    private fun choosePlayableAlternative(alternatives: List<CandidateProbe>): IptvChannel? =
        alternatives.asSequence()
            .filter { it.channel.hasVideo != false }
            .sortedWith(
                compareBy<CandidateProbe> { if (it.mediaConfirmed) 0 else 1 }
                    .thenBy { videoConfidence(it.channel.hasVideo) }
                    .thenBy { audioPreference(it.channel.hasAudio) }
                    .thenBy { it.responseTimeMs }
            )
            .firstOrNull()
            ?.channel

    private fun videoConfidence(hasVideo: Boolean?): Int = when (hasVideo) {
        true -> 0
        null -> 1
        false -> 2
    }

    private fun audioPreference(hasAudio: Boolean?): Int = when (hasAudio) {
        true -> 0
        null -> 1
        false -> 2
    }

    private fun inspectHlsPlaylist(
        channel: IptvChannel,
        playlistText: String,
        playlistUrl: String,
        elapsedMs: Long,
        depth: Int,
        masterVideo: Boolean?,
        masterAudio: Boolean?,
        context: ProbeContext
    ): CandidateProbe? {
        val plan = IptvMediaProbe.parseHlsPlaylist(playlistText, playlistUrl) ?: return null
        if (plan.variants.isNotEmpty()) {
            if (depth >= MAX_HLS_PLAYLIST_DEPTH) return null
            for (variant in plan.variants.take(MAX_HLS_VARIANTS_TO_PROBE)) {
                val nextPlaylist = fetch(
                    variant.playlistUrl,
                    range = "bytes=0-${PLAYLIST_MAX_BYTES - 1}",
                    limit = PLAYLIST_MAX_BYTES,
                    context = context
                ) ?: continue
                val nextText = nextPlaylist.bytes.toString(Charsets.UTF_8)
                    .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                val candidate = inspectHlsPlaylist(
                    channel = channel,
                    playlistText = nextText,
                    playlistUrl = variant.playlistUrl,
                    elapsedMs = elapsedMs + nextPlaylist.elapsedMs,
                    depth = depth + 1,
                    masterVideo = variant.videoAvailable ?: masterVideo,
                    masterAudio = variant.audioAvailable ?: masterAudio,
                    context = context
                )
                if (candidate != null) return candidate
            }
            return CandidateProbe(
                channel = channel.copy(
                    streamMimeType = "application/x-mpegURL",
                    hasVideo = plan.videoAvailable ?: masterVideo,
                    hasAudio = plan.audioAvailable ?: masterAudio
                ),
                responseTimeMs = elapsedMs,
                mediaConfirmed = false
            )
        }
        if (plan.segmentUrl.isNullOrBlank()) return null
        return CandidateProbe(
            channel = channel.copy(
                streamMimeType = "application/x-mpegURL",
                hasAudio = plan.audioAvailable ?: masterAudio,
                hasVideo = plan.videoAvailable ?: masterVideo
            ),
            responseTimeMs = elapsedMs,
            mediaConfirmed = false
        )
    }

    private fun hostState(url: String): HostProbeState {
        val host = runCatching { URL(url).host.lowercase(Locale.ROOT) }.getOrDefault(url)
        return hostStates.getOrPut(host) { HostProbeState() }
    }

    private fun mediaMimeType(url: String, contentType: String): String {
        val type = contentType.substringBefore(';').trim()
        if (type.startsWith("video/", ignoreCase = true)) return type
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return when {
            path.endsWith(".m3u8") -> "application/x-mpegURL"
            path.endsWith(".ts") -> "video/mp2t"
            path.endsWith(".mp4") || path.endsWith(".m4s") -> "video/mp4"
            else -> type
        }
    }

    private fun hasSupportedMediaType(url: String, contentType: String): Boolean {
        val type = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return type.startsWith("video/") || type.startsWith("audio/") ||
            type in setOf("application/x-mpegurl", "application/vnd.apple.mpegurl") ||
            listOf(".ts", ".m3u8", ".mp4", ".m4s", ".flv", ".mkv", ".webm", ".mpg", ".mpeg", ".avi", ".mp3", ".aac")
                .any(path::endsWith)
    }

    private fun fetch(url: String, range: String, limit: Int, context: ProbeContext): FetchResult? {
        var attempt = 0
        var rangeHeader: String? = range
        while (attempt < PROBE_ATTEMPTS) {
            val connection = runCatching { URL(url).openConnection() as HttpURLConnection }.getOrNull()
            if (connection == null) {
                context.networkUncertain = true
                attempt++
                if (attempt < PROBE_ATTEMPTS) Thread.sleep(250L)
                continue
            }
            val startedAt = System.nanoTime()
            try {
                connection.connectTimeout = PROBE_CONNECT_TIMEOUT_MS
                connection.readTimeout = PROBE_READ_TIMEOUT_MS
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("User-Agent", PLAYLIST_USER_AGENT)
                rangeHeader?.let { connection.setRequestProperty("Range", it) }
                val status = connection.responseCode
                if (status in setOf(400, 403, 416) && rangeHeader != null) {
                    rangeHeader = null
                    continue
                }
                if (status in 400..499 && status != 429) {
                    if (status in setOf(401, 403)) context.networkUncertain = true
                    return null
                }
                if (status !in 200..299) {
                    context.networkUncertain = true
                    attempt++
                    if (attempt < PROBE_ATTEMPTS) Thread.sleep(250L)
                    continue
                }
                val bytes = connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream(minOf(limit, 16 * 1024))
                    val buffer = ByteArray(8 * 1024)
                    var remaining = limit
                    while (remaining > 0) {
                        val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                        if (count <= 0) break
                        output.write(buffer, 0, count)
                        remaining -= count
                    }
                    output.toByteArray()
                }
                if (bytes.isNotEmpty()) {
                    return FetchResult(
                        bytes = bytes,
                        contentType = connection.contentType.orEmpty(),
                        elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
                    )
                }
                context.networkUncertain = true
            } catch (_: InterruptedException) {
                context.networkUncertain = true
                Thread.currentThread().interrupt()
                return null
            } catch (_: Exception) {
                context.networkUncertain = true
                attempt++
                if (attempt < PROBE_ATTEMPTS) Thread.sleep(250L)
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    fun fetch(url: String): String {
        if (url.startsWith("file:", true) || !url.contains("://")) {
            val file = if (url.startsWith("file:", true)) java.io.File(java.net.URI(url)) else java.io.File(url)
            require(file.isFile && file.canRead()) { "无法读取本地播放列表：$url" }
            require(file.length() <= 80L * 1024 * 1024) { "播放列表超过 80 MB" }
            return file.readText(Charsets.UTF_8)
        }
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        return try {
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 80L * 1024 * 1024) { "播放列表超过 80 MB" }
                    out.append(buffer, 0, count)
                }
                out.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private const val PLAYLIST_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
}
