package com.omniplayer.core.media

import android.content.Context

data class PlaybackLibraryEntry(
    val id: String,
    val title: String,
    val url: String,
    val sourceName: String,
    val poster: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val headers: Map<String, String> = emptyMap()
)

/** Routes player library actions back to the feature that opened the shared player. */
interface PlaybackLibraryGateway {
    fun isFavorite(context: Context, sourceId: String, entry: PlaybackLibraryEntry): Boolean
    fun toggleFavorite(context: Context, sourceId: String, entry: PlaybackLibraryEntry): Boolean
    fun addToPlaylist(context: Context, sourceId: String, entry: PlaybackLibraryEntry)
    fun playlist(context: Context, sourceId: String): List<PlaybackLibraryEntry>
}

object PlaybackLibraryGatewayRegistry {
    @Volatile private var gateway: PlaybackLibraryGateway? = null

    fun register(value: PlaybackLibraryGateway) {
        gateway = value
    }

    fun isFavorite(context: Context, sourceId: String, entry: PlaybackLibraryEntry): Boolean =
        gateway?.isFavorite(context, sourceId, entry) ?: false

    fun toggleFavorite(context: Context, sourceId: String, entry: PlaybackLibraryEntry): Boolean =
        gateway?.toggleFavorite(context, sourceId, entry) ?: false

    fun addToPlaylist(context: Context, sourceId: String, entry: PlaybackLibraryEntry) =
        gateway?.addToPlaylist(context, sourceId, entry)

    fun playlist(context: Context, sourceId: String): List<PlaybackLibraryEntry> =
        gateway?.playlist(context, sourceId).orEmpty()
}
