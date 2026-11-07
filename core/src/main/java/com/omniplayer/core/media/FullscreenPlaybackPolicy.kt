package com.omniplayer.core.media

import kotlin.math.abs

enum class PlaybackGestureAction { NONE, REWIND, FORWARD, PAUSE, PLAY }

/** Gesture thresholds and seek increments shared by full-screen media players. */
object FullscreenPlaybackPolicy {
    const val SEEK_STEP_MS = 5_000L

    data class Seek(val action: PlaybackGestureAction, val targetMs: Long)

    fun isHorizontalSwipe(deltaX: Float, deltaY: Float, distanceThreshold: Float): Boolean =
        distanceThreshold > 0f && abs(deltaX) >= distanceThreshold && abs(deltaX) >= abs(deltaY) * 1.2f

    fun rewindTarget(currentPositionMs: Long): Long = (currentPositionMs - SEEK_STEP_MS).coerceAtLeast(0L)

    fun forwardTarget(currentPositionMs: Long, durationMs: Long): Long =
        if (durationMs > 0L) (currentPositionMs + SEEK_STEP_MS).coerceAtMost(durationMs)
        else currentPositionMs + SEEK_STEP_MS

    fun seekForSwipe(deltaX: Float, deltaY: Float, threshold: Float, currentMs: Long, durationMs: Long): Seek? {
        if (!isHorizontalSwipe(deltaX, deltaY, threshold)) return null
        return if (deltaX < 0f) Seek(PlaybackGestureAction.REWIND, rewindTarget(currentMs))
        else Seek(PlaybackGestureAction.FORWARD, forwardTarget(currentMs, durationMs))
    }

    fun tap(isPlaying: Boolean): PlaybackGestureAction =
        if (isPlaying) PlaybackGestureAction.PAUSE else PlaybackGestureAction.PLAY
}
