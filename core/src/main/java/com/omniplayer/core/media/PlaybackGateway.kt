package com.omniplayer.core.media

import android.content.Context

/** Media feature request passed to the host app's configured player. */
data class PlaybackRequest(
    val url: String,
    val title: String,
    val seriesTitle: String = "",
    val sourceName: String = "",
    val sourceId: String = "",
    val poster: String = "",
    val headers: Map<String, String> = emptyMap(),
    val positionMs: Long = 0L
)

fun interface PlaybackGateway {
    fun play(context: Context, request: PlaybackRequest)
}

/** Feature modules depend on this contract, never on another feature's player implementation. */
object PlaybackGatewayRegistry {
    @Volatile private var gateway: PlaybackGateway? = null

    fun register(value: PlaybackGateway) {
        gateway = value
    }

    fun play(context: Context, request: PlaybackRequest): Boolean {
        val handler = gateway ?: return false
        handler.play(context, request)
        return true
    }
}
