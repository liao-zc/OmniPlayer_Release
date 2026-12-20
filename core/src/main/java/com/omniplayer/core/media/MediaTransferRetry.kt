package com.omniplayer.core.media

import java.io.EOFException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Backoff for resumable HTTP downloads sharing a connection with interactive requests. */
object MediaTransferRetry {
    interface HttpFailure {
        val statusCode: Int
    }

    fun isRetryableStatus(statusCode: Int): Boolean =
        statusCode == 408 || statusCode == 425 || statusCode == 429 || statusCode in 500..599

    fun isTransient(error: Throwable): Boolean {
        val causes = generateSequence(error) { it.cause }
        val response = causes.filterIsInstance<HttpFailure>().firstOrNull()
        if (response != null) return isRetryableStatus(response.statusCode)
        return causes.any {
            it is SocketTimeoutException || it is SocketException || it is UnknownHostException ||
                it is EOFException ||
                (it is ProtocolException && it.message.orEmpty().contains("unexpected end", ignoreCase = true))
        }
    }

    fun delayMs(failureIndex: Int, retryAfter: String? = null): Long? {
        if (failureIndex !in 0..4) return null
        val requestedDelay = retryAfter?.trim()?.toLongOrNull()?.coerceIn(0L, 60L)?.times(1_000L) ?: 0L
        return maxOf(2_000L shl failureIndex, requestedDelay)
    }
}
