package com.omniplayer.network

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Shares parser progress and retry actions between the resolver and native player activities. */
internal object NetworkParserUiState {
    private val mutableMessage = MutableStateFlow("")
    val message = mutableMessage.asStateFlow()

    private val mutableRetryRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val retryRequests = mutableRetryRequests.asSharedFlow()

    fun updateMessage(message: String) {
        mutableMessage.value = message
    }

    fun requestRetry() {
        mutableRetryRequests.tryEmit(Unit)
    }

    fun clear() {
        mutableMessage.value = ""
    }
}
