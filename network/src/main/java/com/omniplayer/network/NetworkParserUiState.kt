package com.omniplayer.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

public data class NetworkDrmConfiguration(
    val schemeUuid: String,
    val licenseUri: String = "",
    val requestHeaders: Map<String, String> = emptyMap()
)

/** Final result of asynchronous script extraction. Pending progress stays in [message]. */
internal sealed interface ScriptExtractionResult {
    val sessionId: Long

    data class Video(
        override val sessionId: Long,
        val url: String,
        val referer: String,
        val cookie: String,
        val userAgent: String,
        val remainingPages: List<String>,
        val fromFallbackPage: Boolean = false,
        val sourceId: String = "",
        val sourceName: String = "",
        val attemptNumber: Int = 0,
        val mimeType: String = "",
        val drmConfiguration: NetworkDrmConfiguration? = null,
        val secondaryAudioUrl: String = ""
    ) : ScriptExtractionResult

    data class Empty(override val sessionId: Long, val reason: String) : ScriptExtractionResult
}

/** Shares parser progress and retry actions between the resolver and native player activities. */
internal object NetworkParserUiState {
    private val sessionIds = AtomicLong()
    private val mutableResult = MutableStateFlow<ScriptExtractionResult?>(null)
    val result = mutableResult.asStateFlow()

    fun beginExtraction(): Long = sessionIds.incrementAndGet().also {
        mutableResult.value = null
        clear()
    }

    fun retryExtraction(sessionId: Long) {
        if (sessionId == sessionIds.get()) mutableResult.value = null
    }

    fun complete(result: ScriptExtractionResult) {
        if (result.sessionId == sessionIds.get() && mutableResult.value == null) {
            mutableResult.value = result
        }
    }

    private val mutableMessage = MutableStateFlow("")
    val message = mutableMessage.asStateFlow()

    private val mutableRetryRequests = MutableStateFlow(0L)
    val retryRequests = mutableRetryRequests.asStateFlow()

    fun updateMessage(message: String) {
        mutableMessage.value = message
    }

    fun requestRetry() {
        mutableRetryRequests.update { it + 1 }
    }

    fun clear() {
        mutableMessage.value = ""
    }
}
