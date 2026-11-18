package com.omniplayer.network

/** Gives a rendered page video a bounded chance to expose its public media address. */
internal class NetworkPlaybackActivityMonitor(
    private val pagePlaybackGraceMs: Long = 20_000L,
    private val maxRouteHoldMs: Long = 20_000L
) {
    private var pagePlaybackActive = false
    private var firstPagePlaybackAt = 0L
    private var lastPagePlaybackAt = 0L
    /** Returns true when the page's current playing state changed. */
    @Synchronized
    fun updatePagePlayback(isPlaying: Boolean, now: Long): Boolean {
        val changed = pagePlaybackActive != isPlaying
        pagePlaybackActive = isPlaying
        if (isPlaying) {
            if (firstPagePlaybackAt == 0L) firstPagePlaybackAt = now
            lastPagePlaybackAt = now
        }
        return changed
    }

    @Synchronized
    fun shouldHoldRoute(now: Long): Boolean {
        return recentlyActive(firstPagePlaybackAt, maxRouteHoldMs, now) &&
            (pagePlaybackActive || recentlyActive(lastPagePlaybackAt, pagePlaybackGraceMs, now))
    }

    @Synchronized
    fun reset() {
        pagePlaybackActive = false
        firstPagePlaybackAt = 0L
        lastPagePlaybackAt = 0L
    }

    private fun recentlyActive(timestamp: Long, graceMs: Long, now: Long): Boolean =
        timestamp > 0L && now >= timestamp && now - timestamp <= graceMs
}
