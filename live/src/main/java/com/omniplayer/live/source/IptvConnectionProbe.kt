package com.omniplayer.live.source

import java.net.HttpURLConnection
import java.net.URL

data class IptvConnectionProbeResult(
    val statusCode: Int,
    val elapsedMs: Long
)

/** Measures a small GET and retries servers that reject byte-range requests. */
object IptvConnectionProbe {
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 5_000
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun probe(url: String): IptvConnectionProbeResult {
        val startedAt = System.nanoTime()
        var status = request(url, useRange = true)
        if (status in setOf(400, 403, 416)) status = request(url, useRange = false)
        val elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
        return IptvConnectionProbeResult(status, elapsedMs)
    }

    private fun request(url: String, useRange: Boolean): Int {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            if (useRange) connection.setRequestProperty("Range", "bytes=0-0")
            val status = connection.responseCode
            if (status in 200..299) connection.inputStream.use { it.read() }
            status
        } finally {
            connection.disconnect()
        }
    }
}
