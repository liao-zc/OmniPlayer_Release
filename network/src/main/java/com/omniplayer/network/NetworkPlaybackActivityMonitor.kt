package com.omniplayer.network

/** Combines page playback signals with recent media traffic and system audio state. */
internal class NetworkPlaybackActivityMonitor(
    private val mediaTrafficGraceMs: Long = 90_000L,
    private val pagePlaybackGraceMs: Long = 20_000L
) {
    private var pagePlaybackActive = false
    private var lastPagePlaybackAt = 0L
    private var lastMediaRequestAt = 0L

    @Synchronized
    fun recordMediaRequest(now: Long) {
        lastMediaRequestAt = now
    }

    /** Returns true when the page's current playing state changed. */
    @Synchronized
    fun updatePagePlayback(isPlaying: Boolean, now: Long): Boolean {
        val changed = pagePlaybackActive != isPlaying
        pagePlaybackActive = isPlaying
        if (isPlaying) lastPagePlaybackAt = now
        return changed
    }

    @Synchronized
    fun shouldHoldRoute(systemAudioActive: Boolean, now: Long): Boolean {
        if (pagePlaybackActive || recentlyActive(lastPagePlaybackAt, pagePlaybackGraceMs, now)) return true
        return systemAudioActive && recentlyActive(lastMediaRequestAt, mediaTrafficGraceMs, now)
    }

    private fun recentlyActive(timestamp: Long, graceMs: Long, now: Long): Boolean =
        timestamp > 0L && now >= timestamp && now - timestamp <= graceMs
}
