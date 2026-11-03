package com.omniplayer.magnet

import kotlin.math.abs

enum class FullscreenPlaybackAction { NONE, REWIND, FORWARD, PAUSE, PLAY }

object FullscreenPlaybackGesture {
    data class Seek(val action: FullscreenPlaybackAction, val targetMs: Long)

    /** TC-053.5: accept only intentional, predominantly horizontal gestures. */
    fun isHorizontalSwipe(deltaX: Float, deltaY: Float, distanceThreshold: Float): Boolean =
        distanceThreshold > 0f && abs(deltaX) >= distanceThreshold && abs(deltaX) >= abs(deltaY) * 1.2f

    /** TC-053.6: rewind by 15 seconds and clamp at the start. */
    fun rewindTarget(currentPositionMs: Long): Long = (currentPositionMs - 15_000L).coerceAtLeast(0L)

    /** TC-053.7: advance by 15 seconds and clamp at the known duration. */
    fun forwardTarget(currentPositionMs: Long, durationMs: Long): Long =
        if (durationMs > 0L) (currentPositionMs + 15_000L).coerceAtMost(durationMs)
        else currentPositionMs + 15_000L

    /** TC-053.1 / TC-053.2: translate an accepted left/right gesture to a seek. */
    fun seekForSwipe(
        deltaX: Float,
        deltaY: Float,
        distanceThreshold: Float,
        currentPositionMs: Long,
        durationMs: Long
    ): Seek? {
        if (!isHorizontalSwipe(deltaX, deltaY, distanceThreshold)) return null
        return if (deltaX < 0f) {
            Seek(FullscreenPlaybackAction.REWIND, rewindTarget(currentPositionMs))
        } else {
            Seek(FullscreenPlaybackAction.FORWARD, forwardTarget(currentPositionMs, durationMs))
        }
    }

    /** TC-053.3 / TC-053.4: a confirmed tap toggles the playback intent. */
    fun tap(isPlaying: Boolean): FullscreenPlaybackAction =
        if (isPlaying) FullscreenPlaybackAction.PAUSE else FullscreenPlaybackAction.PLAY
}
