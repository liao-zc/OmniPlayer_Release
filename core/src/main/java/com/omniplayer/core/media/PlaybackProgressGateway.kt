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

fun interface PlaybackPositionGateway {
    fun position(context: Context, sourceId: String, url: String): Long
}

object PlaybackPositionGatewayRegistry {
    @Volatile private var gateway: PlaybackPositionGateway? = null

    fun register(value: PlaybackPositionGateway) {
        gateway = value
    }

    fun position(context: Context, sourceId: String, url: String): Long =
        gateway?.position(context, sourceId, url)?.coerceAtLeast(0L) ?: 0L
}
