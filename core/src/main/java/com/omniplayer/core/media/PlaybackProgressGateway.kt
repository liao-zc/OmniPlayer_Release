package com.omniplayer.core.media

import android.content.Context

fun interface PlaybackProgressGateway {
    fun update(context: Context, sourceId: String, url: String, positionMs: Long, durationMs: Long)
}

object PlaybackProgressGatewayRegistry {
    @Volatile private var gateway: PlaybackProgressGateway? = null

    fun register(value: PlaybackProgressGateway) {
        gateway = value
    }

    fun update(context: Context, sourceId: String, url: String, positionMs: Long, durationMs: Long) {
        gateway?.update(context, sourceId, url, positionMs, durationMs)
    }
}
