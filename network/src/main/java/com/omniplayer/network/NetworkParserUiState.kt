package com.omniplayer.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Shares parser progress and retry actions between the resolver and native player activities. */
internal object NetworkParserUiState {
    private val mutableMessage = MutableStateFlow("")
    val message = mutableMessage.asStateFlow()

    private val mutableRetryRequests = MutableStateFlow(0L)
    val retryRequests = mutableRetryRequests.asStateFlow()

    private val mutableWebPlaybackVisible = MutableStateFlow(false)
    val webPlaybackVisible = mutableWebPlaybackVisible.asStateFlow()

    fun updateMessage(message: String) {
        mutableMessage.value = message
    }

    fun requestRetry() {
        mutableRetryRequests.update { it + 1 }
    }

    fun showWebPlayback() {
        mutableWebPlaybackVisible.value = true
    }

    fun clear() {
        mutableMessage.value = ""
        mutableWebPlaybackVisible.value = false
    }
}
