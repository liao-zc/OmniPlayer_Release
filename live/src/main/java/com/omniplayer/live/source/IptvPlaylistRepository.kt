package com.omniplayer.live

import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.source.IptvMediaProbe
import com.omniplayer.live.source.IptvMediaInspection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
object IptvPlaylistRepository {
    private const val PROBE_CONCURRENCY = 256
    private const val PLAYLIST_MAX_BYTES = 64 * 1024
    private const val MEDIA_MAX_BYTES = 64 * 1024
    private const val PROBE_CONNECT_TIMEOUT_MS = 4_000
    private const val PROBE_READ_TIMEOUT_MS = 4_000
    private val probeDispatcher = Dispatchers.IO.limitedParallelism(PROBE_CONCURRENCY)

    private data class CandidateProbe(
        val channel: IptvChannel,
        val responseTimeMs: Long,
        val segmentUrl: String? = null,
        val segmentRange: String? = null,
        val initializationUrl: String? = null,
        val encrypted: Boolean = false
    )

    private data class FetchResult(
        val bytes: ByteArray,
        val contentType: String,
        val elapsedMs: Long
    )

    suspend fun selectFastestPlayable(
        candidates: List<IptvChannel>,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): List<IptvChannel> = coroutineScope {
        if (candidates.isEmpty()) {
            onProgress(0, 0)
            return@coroutineScope emptyList()
        }

        val totalWork = candidates.size
        val completed = AtomicInteger()
        onProgress(0, totalWork)

        val probed = candidates.map { channel ->
            async(probeDispatcher) {
                try {
                    inspectCandidate(channel)
                } finally {
                    onProgress(completed.incrementAndGet(), totalWork)
                }
            }
        }.awaitAll().filterNotNull()

        probed.groupBy { it.channel.name.trim().lowercase(Locale.ROOT) }
            .values.mapNotNull(::choosePlayableAlternative)
    }

    private fun inspectCandidate(channel: IptvChannel): CandidateProbe? {
        val startedAt = System.nanoTime()
        val first = fetch(channel.url, range = "bytes=0-${PLAYLIST_MAX_BYTES - 1}", limit = PLAYLIST_MAX_BYTES)
            ?: return null
        val firstText = first.bytes.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')

        if (firstText.startsWith("#EXTM3U", ignoreCase = true)) {
            var playlistUrl = channel.url
            var playlistText = firstText
            var plan = IptvMediaProbe.parseHlsPlaylist(playlistText, playlistUrl) ?: return null
            repeat(2) {
                val nextPlaylistUrl = plan.nextPlaylistUrl ?: return@repeat
                playlistUrl = nextPlaylistUrl
                val nextPlaylist = fetch(
                    playlistUrl,
                    range = "bytes=0-${PLAYLIST_MAX_BYTES - 1}",
                    limit = PLAYLIST_MAX_BYTES
                ) ?: return null
                playlistText = nextPlaylist.bytes.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                plan = IptvMediaProbe.parseHlsPlaylist(playlistText, playlistUrl) ?: return null
            }
            if (plan.segmentUrl.isNullOrBlank()) return null
            val candidate = CandidateProbe(
                channel = channel.copy(
                    streamMimeType = "application/x-mpegURL",
                    hasAudio = plan.audioAvailable
                ),
                responseTimeMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L),
                segmentUrl = plan.segmentUrl,
                segmentRange = plan.segmentRange,
                initializationUrl = plan.initializationUrl,
                encrypted = plan.encrypted
            )
            return inspectHlsSegment(candidate)
        }

        val inspection = IptvMediaProbe.inspectMedia(first.bytes, first.contentType) ?: return null
        if (inspection.hasVideo != true) return null
        return CandidateProbe(
            channel = channel.copy(
                streamMimeType = inspection.mimeType,
                hasVideo = inspection.hasVideo,
                hasAudio = inspection.hasAudio
            ),
            responseTimeMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L),
        )
    }

    private fun choosePlayableAlternative(alternatives: List<CandidateProbe>): IptvChannel? =
        alternatives.asSequence()
            .filter { it.channel.hasVideo == true }
            .sortedWith(compareBy<CandidateProbe> { audioPreference(it.channel.hasAudio) }.thenBy { it.responseTimeMs })
            .firstOrNull()
            ?.channel

    private fun audioPreference(hasAudio: Boolean?): Int = when (hasAudio) {
        true -> 0
        null -> 1
        false -> 2
    }

    private fun inspectHlsSegment(candidate: CandidateProbe): CandidateProbe? {
        var initializationInspection: IptvMediaInspection? = null
        var initializationElapsedMs = 0L
        candidate.initializationUrl?.let { url ->
            val initialization = fetch(url, "bytes=0-${MEDIA_MAX_BYTES - 1}", MEDIA_MAX_BYTES)
            if (initialization != null) {
                initializationElapsedMs = initialization.elapsedMs
                initializationInspection = IptvMediaProbe.inspectMedia(initialization.bytes, initialization.contentType)
            }
        }

        val segment = fetch(
            candidate.segmentUrl ?: return null,
            candidate.segmentRange ?: "bytes=0-${MEDIA_MAX_BYTES - 1}",
            MEDIA_MAX_BYTES
        ) ?: return null
        val segmentInspection = IptvMediaProbe.inspectMedia(segment.bytes, segment.contentType)
        if (segmentInspection == null && (!candidate.encrypted || segment.bytes.size < 188)) return null
        val hasVideo = segmentInspection?.hasVideo ?: initializationInspection?.hasVideo
        val hasAudio = segmentInspection?.hasAudio ?: initializationInspection?.hasAudio
        if (hasVideo != true) return null
        return candidate.copy(
            channel = candidate.channel.copy(
                streamMimeType = "application/x-mpegURL",
                hasVideo = hasVideo,
                hasAudio = hasAudio ?: candidate.channel.hasAudio
            ),
            responseTimeMs = candidate.responseTimeMs + initializationElapsedMs + segment.elapsedMs
        )
    }

    private fun fetch(url: String, range: String, limit: Int): FetchResult? {
        val connection = runCatching { URL(url).openConnection() as HttpURLConnection }.getOrNull() ?: return null
        val startedAt = System.nanoTime()
        return try {
            connection.connectTimeout = PROBE_CONNECT_TIMEOUT_MS
            connection.readTimeout = PROBE_READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", PLAYLIST_USER_AGENT)
            connection.setRequestProperty("Range", range)
            val status = connection.responseCode
            if (status !in 200..299) return null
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
            if (bytes.isEmpty()) return null
            FetchResult(
                bytes = bytes,
                contentType = connection.contentType.orEmpty(),
                elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
            )
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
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
