package com.omniplayer.live

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import com.omniplayer.live.model.IptvChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
object IptvPlaylistRepository {
    private const val PROBE_CONCURRENCY = 128
    private const val PROBE_CONNECT_TIMEOUT_MS = 5_000
    private const val PROBE_READ_TIMEOUT_MS = 5_000
    private val probeDispatcher = Dispatchers.IO.limitedParallelism(PROBE_CONCURRENCY)

    suspend fun selectFastestPlayable(
        candidates: List<IptvChannel>,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): List<IptvChannel> = coroutineScope {
        val semaphore = Semaphore(PROBE_CONCURRENCY)
        val completed = AtomicInteger()
        val measured = candidates.map { channel ->
            async(probeDispatcher) {
                try {
                    semaphore.withPermit { probe(channel)?.let { channel to it } }
                } finally {
                    onProgress(completed.incrementAndGet(), candidates.size)
                }
            }
        }.awaitAll().filterNotNull()
        measured.groupBy { it.first.name.trim().lowercase(Locale.ROOT) }
            .values.mapNotNull { alternatives -> alternatives.minByOrNull { it.second }?.first }
    }

    private fun probe(channel: IptvChannel): Long? = runCatching {
        val started = System.nanoTime()
        val connection = URL(channel.url).openConnection() as HttpURLConnection
        connection.connectTimeout = PROBE_CONNECT_TIMEOUT_MS
        connection.readTimeout = PROBE_READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Range", "bytes=0-255")
        try {
            val code = connection.responseCode
            if (code !in 200..299) return null
            val stream = connection.inputStream
            val prefix = ByteArray(256)
            val count = stream.use { it.read(prefix) }
            if (count <= 0) return null
            ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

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
                    require(total <= 80 * 1024 * 1024) { "播放列表超过 80 MB" }
                    out.append(buffer, 0, count)
                }
                out.toString()
            }
        } finally {
            connection.disconnect()
        }
    }
}
