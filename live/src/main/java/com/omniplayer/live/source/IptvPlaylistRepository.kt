package com.omniplayer.live

import android.content.Context
import android.os.SystemClock
import com.omniplayer.core.media.MediaHttpTimeouts
import com.omniplayer.core.media.MediaNetworkDiagnostics
import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvRankedChannelCandidates
import com.omniplayer.live.model.IptvStreamAlternative
import com.omniplayer.live.source.IptvMediaMimeType
import com.omniplayer.live.source.IptvMediaProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
object IptvPlaylistRepository {
    private const val PROBE_CONCURRENCY = 12
    private const val PER_HOST_CONCURRENCY = 3
    private const val ACCESSIBILITY_PROBE_MAX_BYTES = 4 * 1024
    private const val INITIAL_CONNECT_TIMEOUT_MS = 3_000
    private const val INITIAL_READ_TIMEOUT_MS = 3_000
    private const val RETRY_CONNECT_TIMEOUT_MS = 5_000
    private const val RETRY_READ_TIMEOUT_MS = 5_000
    private const val PROBE_ATTEMPTS = 1
    private val probeDispatcher = Dispatchers.IO.limitedParallelism(PROBE_CONCURRENCY)
    private val blockingProbeExecutor = ThreadPoolExecutor(
        PROBE_CONCURRENCY,
        PROBE_CONCURRENCY,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        ThreadFactory { task -> Thread(task, "iptv-source-probe").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )
    private const val HOST_PROBE_TIMEOUT_MS = 11_000L
    private val globalProbeSemaphore = Semaphore(PROBE_CONCURRENCY)

    private data class CandidateProbe(val channel: IptvChannel, val responseTimeMs: Long)

    private data class FetchResult(val contentType: String, val bytes: ByteArray)

    private data class CandidateResult(
        val channel: IptvChannel,
        val probe: CandidateProbe?,
        val networkUncertain: Boolean
    )

    private data class RankedCandidate(
        val channel: IptvChannel,
        val groupKey: String,
        val responseTimeMs: Long
    )

    private class ProbeContext(@Volatile var networkUncertain: Boolean = false) {
        @Volatile var cancelled = false
        @Volatile var activeConnection: HttpURLConnection? = null

        fun abort() {
            cancelled = true
            activeConnection?.disconnect()
        }
    }

    fun uniqueChannelGroupCount(candidates: List<IptvChannel>): Int =
        buildChannelGroupKeys(candidates).values.distinct().size

    suspend fun rankReachableCandidates(
        candidates: List<IptvChannel>,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): List<IptvRankedChannelCandidates> = coroutineScope {
        if (candidates.isEmpty()) {
            onProgress(0, 0)
            return@coroutineScope emptyList()
        }

        val candidatesByUrl = candidates.groupBy { it.url.trim() }
        val groupKeyById = buildChannelGroupKeys(candidates)
        val uniqueCandidates = candidatesByUrl.values.map { it.first() }
        val totalWork = uniqueCandidates.size
        val completed = AtomicInteger()
        val hostSemaphores = ConcurrentHashMap<String, Semaphore>()
        onProgress(0, totalWork)

        val results = uniqueCandidates.map { channel ->
            async(probeDispatcher) {
                try {
                    val hostSemaphore = hostSemaphores.getOrPut(hostKey(channel.url)) {
                        Semaphore(PER_HOST_CONCURRENCY)
                    }
                    probeCandidateWithRetry(channel, hostSemaphore)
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
                        val groupKey = groupKeyById[original.id] ?: channelGroupKey(original)
                        add(
                            RankedCandidate(
                                channel = original.copy(
                                    streamMimeType = probe.channel.streamMimeType,
                                    hasVideo = probe.channel.hasVideo,
                                    hasAudio = probe.channel.hasAudio,
                                    playbackVerified = false,
                                    networkMediaConfirmed = false,
                                    connectionTimeMs = probe.responseTimeMs
                                ),
                                groupKey = groupKey,
                                responseTimeMs = probe.responseTimeMs
                            )
                        )
                    }
                }
            }
        }
        val canonicalChannelsByGroup = candidates
            .groupBy { groupKeyById[it.id] ?: channelGroupKey(it) }
            .mapValues { (_, channels) -> channels.first() }
        val preferredLogosByGroup = candidates
            .groupBy { groupKeyById[it.id] ?: channelGroupKey(it) }
            .mapValues { (_, channels) -> preferredChannelLogo(channels) }
        ranked.groupBy { it.groupKey }
            .map { (groupKey, alternatives) ->
                val canonical = canonicalChannelsByGroup[groupKey] ?: alternatives.first().channel
                IptvRankedChannelCandidates(
                    name = canonical.name,
                    candidates = alternatives
                        .sortedWith(compareBy<RankedCandidate> { it.responseTimeMs }
                            .thenBy { it.channel.url })
                        .distinctBy { it.channel.url.trim() }
                        .map {
                            it.channel.copy(
                                name = canonical.name,
                                group = canonical.group,
                                logo = canonical.logo.ifBlank { preferredLogosByGroup[groupKey].orEmpty() },
                                legacyId = canonical.legacyId,
                                id = canonical.id
                            )
                        }
                )
            }
    }

    suspend fun selectFastestNetworkCandidate(
        candidates: List<IptvChannel>,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): List<IptvChannel> = selectFastestFromRanked(rankReachableCandidates(candidates, onProgress))

    fun selectFastestFromRanked(ranked: List<IptvRankedChannelCandidates>): List<IptvChannel> =
        ranked.mapNotNull { group ->
            val ordered = group.candidates.distinctBy { it.url.trim() }
            ordered.firstOrNull()?.copy(
                connectionTimeMs = ordered.first().connectionTimeMs,
                alternateStreams = ordered.drop(1).map {
                    IptvStreamAlternative(it.url, it.streamMimeType, it.connectionTimeMs)
                }
            )
        }

    private suspend fun inspectCandidateWithTimeout(
        channel: IptvChannel,
        context: ProbeContext,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): CandidateResult = try {
        val probe = withTimeout(HOST_PROBE_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val futureRef = AtomicReference<Future<*>?>()
                continuation.invokeOnCancellation {
                    context.abort()
                    futureRef.get()?.let { future ->
                        blockingProbeExecutor.remove(future as? Runnable ?: return@let)
                        future.cancel(true)
                    }
                }
                try {
                    val future = blockingProbeExecutor.submit {
                        try {
                            val result = inspectCandidate(channel, context, connectTimeoutMs, readTimeoutMs)
                            if (continuation.isActive) continuation.resumeWith(Result.success(result))
                        } catch (failure: Exception) {
                            if (continuation.isActive) continuation.resumeWith(Result.failure(failure))
                        }
                    }
                    futureRef.set(future)
                    if (!continuation.isActive) {
                        (future as? Runnable)?.let(blockingProbeExecutor::remove)
                        future.cancel(true)
                    }
                } catch (_: RejectedExecutionException) {
                    context.networkUncertain = true
                    continuation.resumeWith(Result.success(null))
                }
            }
        }
        CandidateResult(channel, probe, networkUncertain = context.networkUncertain)
    } catch (_: TimeoutCancellationException) {
        context.abort()
        context.networkUncertain = true
        CandidateResult(channel, null, networkUncertain = true)
    }

    private fun inspectCandidate(
        channel: IptvChannel,
        context: ProbeContext,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): CandidateProbe? {
        val startedAt = System.nanoTime()
        val first = fetch(
            channel.url,
            range = "bytes=0-${ACCESSIBILITY_PROBE_MAX_BYTES - 1}",
            limit = ACCESSIBILITY_PROBE_MAX_BYTES,
            context = context,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs
        )
            ?: return null
        val bodyPrefix = first.bytes.take(64).toByteArray()
            .toString(Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val contentType = first.contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        val isHls = bodyPrefix.startsWith("#EXTM3U", ignoreCase = true)
        val isDash = contentType.contains("dash+xml") || IptvMediaProbe.isPlausibleDashManifest(first.bytes)
        if (!isDash && IptvMediaProbe.looksLikeErrorDocument(first.bytes)) return null
        if (isHls && !IptvMediaProbe.isPlausibleHlsPlaylist(first.bytes)) return null
        if (isDash && !IptvMediaProbe.isPlausibleDashManifest(first.bytes)) return null
        val isTextResponse = contentType.startsWith("text/") ||
            contentType.contains("json") || contentType.contains("xml")
        if (isTextResponse && !isHls && !isDash && !IptvMediaProbe.isPlausibleMedia(first.bytes)) return null
        return CandidateProbe(
            channel = channel.copy(
                streamMimeType = IptvMediaMimeType.fromResponse(channel.url, first.contentType, first.bytes),
                hasVideo = null,
                hasAudio = null,
                playbackVerified = false,
                networkMediaConfirmed = false
            ),
            responseTimeMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L),
        )
    }

    private fun hostKey(url: String): String {
        val host = runCatching { URL(url).host.lowercase(Locale.ROOT) }.getOrDefault(url)
        return host
    }

    private fun channelGroupKey(channel: IptvChannel): String {
        return channelAliases(channel).minOrNull() ?: "fallback:${channel.id}"
    }

    private fun normalizeChannelIdentity(value: String): String =
        value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() || it == '+' }

    private fun channelAliases(channel: IptvChannel): List<String> = buildList {
        normalizeChannelIdentity(channel.legacyId).takeIf(String::isNotEmpty)?.let { add("id:$it") }
        normalizeChannelIdentity(channel.name).takeIf(String::isNotEmpty)?.let { add("name:$it") }
    }

    private fun buildChannelGroupKeys(candidates: List<IptvChannel>): Map<String, String> {
        if (candidates.isEmpty()) return emptyMap()
        val parents = IntArray(candidates.size) { it }
        fun root(index: Int): Int {
            var current = index
            while (parents[current] != current) {
                parents[current] = parents[parents[current]]
                current = parents[current]
            }
            return current
        }
        fun union(first: Int, second: Int) {
            val firstRoot = root(first)
            val secondRoot = root(second)
            if (firstRoot != secondRoot) parents[secondRoot] = firstRoot
        }

        val aliasOwners = HashMap<String, Int>(candidates.size * 2)
        val aliasesByIndex = ArrayList<List<String>>(candidates.size)
        candidates.forEachIndexed { index, channel ->
            val aliases = channelAliases(channel).ifEmpty { listOf("fallback:${channel.id}") }
            aliasesByIndex += aliases
            aliases.forEach { alias -> aliasOwners.putIfAbsent(alias, index)?.let { union(index, it) } }
        }

        val canonicalAliasByRoot = HashMap<Int, String>()
        candidates.indices.forEach { index ->
            val component = root(index)
            aliasesByIndex[index].forEach { alias ->
                val current = canonicalAliasByRoot[component]
                if (current == null || alias < current) canonicalAliasByRoot[component] = alias
            }
        }
        return buildMap(candidates.size) {
            candidates.forEachIndexed { index, channel -> put(channel.id, canonicalAliasByRoot.getValue(root(index))) }
        }
    }

    private suspend fun probeCandidateWithRetry(
        channel: IptvChannel,
        hostSemaphore: Semaphore
    ): CandidateResult {
        val firstContext = ProbeContext()
        val first = hostSemaphore.withPermit {
            globalProbeSemaphore.withPermit {
                inspectCandidateWithTimeout(
                    channel,
                    firstContext,
                    INITIAL_CONNECT_TIMEOUT_MS,
                    INITIAL_READ_TIMEOUT_MS
                )
            }
        }
        if (first.probe != null || !first.networkUncertain) return first

        delay(300L)
        val retryContext = ProbeContext()
        val retry = hostSemaphore.withPermit {
            globalProbeSemaphore.withPermit {
                inspectCandidateWithTimeout(
                    channel,
                    retryContext,
                    RETRY_CONNECT_TIMEOUT_MS,
                    RETRY_READ_TIMEOUT_MS
                )
            }
        }
        return CandidateResult(
            channel = channel,
            probe = retry.probe,
            networkUncertain = first.networkUncertain || retry.networkUncertain
        )
    }

    private fun fetch(
        url: String,
        range: String,
        limit: Int,
        context: ProbeContext,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): FetchResult? {
        var attempt = 0
        var rangeHeader: String? = range
        while (attempt < PROBE_ATTEMPTS) {
            if (context.cancelled) return null
            val connection = runCatching { URL(url).openConnection() as HttpURLConnection }.getOrNull()
            if (connection == null) {
                context.networkUncertain = true
                attempt++
                continue
            }
            context.activeConnection = connection
            if (context.cancelled) {
                connection.disconnect()
                context.activeConnection = null
                return null
            }
            try {
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("User-Agent", PLAYLIST_USER_AGENT)
                rangeHeader?.let { connection.setRequestProperty("Range", it) }
                val status = connection.responseCode
                if (status in setOf(400, 403, 416) && rangeHeader != null) {
                    rangeHeader = null
                    continue
                }
                if (status in 400..499 && status != 429) {
                    // Once the non-Range retry also gets 401/403, this endpoint is not
                    // usable by the player. Do not preserve it as a network-uncertain fallback.
                    return null
                }
                if (status !in 200..299) {
                    context.networkUncertain = true
                    attempt++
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
                        contentType = connection.contentType.orEmpty(),
                        bytes = bytes
                    )
                }
                context.networkUncertain = true
                attempt++
                if (attempt < PROBE_ATTEMPTS) Thread.sleep(250L)
            } catch (_: InterruptedException) {
                context.networkUncertain = true
                Thread.currentThread().interrupt()
                return null
            } catch (_: Exception) {
                context.networkUncertain = true
                attempt++
            } finally {
                connection.disconnect()
                if (context.activeConnection === connection) context.activeConnection = null
            }
        }
        return null
    }

    fun fetch(url: String, context: Context? = null): String {
        if (url.startsWith("file:", true) || !url.contains("://")) {
            val file = if (url.startsWith("file:", true)) java.io.File(java.net.URI(url)) else java.io.File(url)
            require(file.isFile && file.canRead()) { "无法读取本地播放列表：$url" }
            require(file.length() <= 80L * 1024 * 1024) { "播放列表超过 80 MB" }
            return file.readText(Charsets.UTF_8)
        }
        val startedAt = SystemClock.elapsedRealtime()
        context?.let { MediaNetworkDiagnostics.logStart(it, "iptv-subscription", url) }
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = MediaHttpTimeouts.CONNECT_TIMEOUT_MS
        connection.readTimeout = MediaHttpTimeouts.READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", PLAYLIST_USER_AGENT)
        return try {
            val status = connection.responseCode
            context?.let {
                MediaNetworkDiagnostics.logResponse(
                    it,
                    "iptv-subscription",
                    url,
                    status,
                    SystemClock.elapsedRealtime() - startedAt
                )
            }
            if (status !in 200..299) throw java.io.IOException("直播订阅返回 HTTP $status")
            val responseCharset = Regex("(?i)charset\\s*=\\s*[\\\"']?([^;\\\"'\\s]+)")
                .find(connection.contentType.orEmpty())?.groupValues?.get(1)
                ?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            connection.inputStream.bufferedReader(responseCharset).use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(16 * 1024)
                var total = 0
                var lastLogAt = startedAt
                var lastLogChars = 0
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 80L * 1024 * 1024) { "播放列表超过 80 MB" }
                    out.append(buffer, 0, count)
                    val now = SystemClock.elapsedRealtime()
                    if (context != null && now - lastLogAt >= 10_000L) {
                        val windowChars = total - lastLogChars
                        MediaNetworkDiagnostics.logProgress(
                            context,
                            "iptv-subscription",
                            url,
                            windowChars.toLong() * 1_000L / (now - lastLogAt),
                            windowChars.toLong()
                        )
                        lastLogAt = now
                        lastLogChars = total
                    }
                }
                context?.let {
                    MediaNetworkDiagnostics.logComplete(
                        it,
                        "iptv-subscription",
                        url,
                        total.toLong(),
                        SystemClock.elapsedRealtime() - startedAt
                    )
                }
                out.toString()
            }
        } catch (error: Exception) {
            context?.let { MediaNetworkDiagnostics.logFailure(it, "iptv-subscription", url, error) }
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private const val PLAYLIST_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

}

internal fun preferredChannelLogo(channels: List<IptvChannel>): String =
    channels.firstNotNullOfOrNull { it.logo.trim().takeIf(String::isNotEmpty) }.orEmpty()
