package com.omniplayer.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong
import android.util.Log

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
        val fromFallbackPage: Boolean = false
    ) : ScriptExtractionResult

    data class Empty(override val sessionId: Long, val reason: String) : ScriptExtractionResult
}

/** Shares parser progress and retry actions between the resolver and native player activities. */
internal object NetworkParserUiState {
    private val sessionIds = AtomicLong()
    private val mutableResult = MutableStateFlow<ScriptExtractionResult?>(null)
    val result = mutableResult.asStateFlow()

    fun beginExtraction(): Long = sessionIds.incrementAndGet().also {
        Log.i(TAG, "begin session=$it")
        mutableResult.value = null
        clear()
    }

    fun retryExtraction(sessionId: Long) {
        if (sessionId == sessionIds.get()) mutableResult.value = null
    }

    fun complete(result: ScriptExtractionResult) {
        val activeSession = sessionIds.get()
        val accepted = result.sessionId == activeSession && mutableResult.value == null
        Log.i(TAG, "complete session=${result.sessionId} active=$activeSession accepted=$accepted result=${result::class.simpleName}")
        if (accepted) {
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

    private const val TAG = "NetworkParserState"
}
