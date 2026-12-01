package com.omniplayer.live

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import com.omniplayer.live.model.IptvChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

object IptvPlaylistRepository {
    suspend fun selectFastestPlayable(candidates: List<IptvChannel>): List<IptvChannel> = coroutineScope {
        candidates.groupBy { it.name.trim().lowercase(Locale.ROOT) }.values.chunked(8).flatMap { batch ->
            batch.map { alternatives ->
                async(Dispatchers.IO) {
                    alternatives.mapNotNull { channel -> probe(channel)?.let { channel to it } }
                        .minByOrNull { it.second }?.first
                }
            }.awaitAll().filterNotNull()
        }
    }

    private fun probe(channel: IptvChannel): Long? = runCatching {
        val started = System.nanoTime()
        val connection = URL(channel.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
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
