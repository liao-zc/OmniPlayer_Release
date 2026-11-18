package com.omniplayer.network

/** Gives a rendered page video a chance to expose its public media address. */
internal class NetworkPlaybackActivityMonitor(
    private val pagePlaybackGraceMs: Long = 20_000L,
    private val frameHeartbeatTimeoutMs: Long = 3_500L,
    private val maxTrackedFrames: Int = 64
) {
    private var mainFramePlaying = false
    private var lastPlaybackAt = 0L
    private data class FrameState(val playing: Boolean, val lastSeenAt: Long)
    private val frames = linkedMapOf<String, FrameState>()
    /** Whole-document report from the injected media scanner (main frame). */
    @Synchronized
    fun updatePagePlayback(isPlaying: Boolean, now: Long): Boolean {
        val changed = mainFramePlaying != isPlaying
        if (isPlaying || mainFramePlaying) lastPlaybackAt = now
        mainFramePlaying = isPlaying
        return changed
    }

    /** Report from a single iframe; parser pages usually host the real player there. */
    @Synchronized
    fun updateFramePlayback(frameId: String, isPlaying: Boolean, now: Long): Boolean {
        if (frameId.isBlank() || frameId.length > 128) return false
        expireFrames(now)
        val previous = frames[frameId]
        if (previous == null && frames.size >= maxTrackedFrames) {
            val oldest = frames.minByOrNull { it.value.lastSeenAt }
            if (oldest?.value?.playing == true) lastPlaybackAt = maxOf(lastPlaybackAt, oldest.value.lastSeenAt)
            oldest?.key?.let(frames::remove)
        }
        frames[frameId] = FrameState(isPlaying, now)
        // Heartbeats refresh lastSeenAt even when state is unchanged. A stop
        // starts the grace period at the stop event, not the last true report.
        if (isPlaying || previous?.playing == true) lastPlaybackAt = now
        return previous?.playing != isPlaying
    }

    @Synchronized
    fun shouldHoldRoute(now: Long): Boolean {
        expireFrames(now)
        // While any frame keeps playing, the route must be held for as long as
        // that playback lasts. A fixed hold window would expire in the middle
        // of an episode and switch away from the page that already renders it,
        // which is exactly what produced "未提取到媒体，正在尝试下一个解析源"
        // while sound was still playing. Only release after playback stopped
        // and the grace window for a late pause/track-change event passed.
        if (mainFramePlaying || frames.values.any { it.playing }) return true
        return recentlyActive(lastPlaybackAt, pagePlaybackGraceMs, now)
    }

    @Synchronized
    fun reset() {
        mainFramePlaying = false
        lastPlaybackAt = 0L
        frames.clear()
    }

    private fun expireFrames(now: Long) {
        val expired = frames.filterValues { state ->
            now >= state.lastSeenAt && now - state.lastSeenAt > frameHeartbeatTimeoutMs
        }
        expired.forEach { (frameId, state) ->
            if (state.playing) lastPlaybackAt = maxOf(lastPlaybackAt, state.lastSeenAt)
            frames.remove(frameId)
        }
    }

    private fun recentlyActive(timestamp: Long, graceMs: Long, now: Long): Boolean =
        timestamp > 0L && now >= timestamp && now - timestamp <= graceMs
}
