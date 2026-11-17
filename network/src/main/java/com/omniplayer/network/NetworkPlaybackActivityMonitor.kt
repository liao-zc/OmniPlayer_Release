package com.omniplayer.network

/** Holds a parser route only while a rendered video element is actively playing. */
internal class NetworkPlaybackActivityMonitor(
    private val pagePlaybackGraceMs: Long = 20_000L
) {
    private var pagePlaybackActive = false
    private var lastPagePlaybackAt = 0L
    /** Returns true when the page's current playing state changed. */
    @Synchronized
    fun updatePagePlayback(isPlaying: Boolean, now: Long): Boolean {
        val changed = pagePlaybackActive != isPlaying
        pagePlaybackActive = isPlaying
        if (isPlaying) lastPagePlaybackAt = now
        return changed
    }

    @Synchronized
    fun shouldHoldRoute(now: Long): Boolean {
        return pagePlaybackActive || recentlyActive(lastPagePlaybackAt, pagePlaybackGraceMs, now)
    }

    private fun recentlyActive(timestamp: Long, graceMs: Long, now: Long): Boolean =
        timestamp > 0L && now >= timestamp && now - timestamp <= graceMs
}
