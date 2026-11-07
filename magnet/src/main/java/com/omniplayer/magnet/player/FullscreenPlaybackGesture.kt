package com.omniplayer.magnet

import com.omniplayer.core.media.FullscreenPlaybackPolicy
import com.omniplayer.core.media.PlaybackGestureAction

enum class FullscreenPlaybackAction { NONE, REWIND, FORWARD, PAUSE, PLAY }

object FullscreenPlaybackGesture {
    data class Seek(val action: FullscreenPlaybackAction, val targetMs: Long)

    /** TC-053.5: accept only intentional, predominantly horizontal gestures. */
    fun isHorizontalSwipe(deltaX: Float, deltaY: Float, distanceThreshold: Float): Boolean =
        FullscreenPlaybackPolicy.isHorizontalSwipe(deltaX, deltaY, distanceThreshold)

    const val seekStepMs = FullscreenPlaybackPolicy.SEEK_STEP_MS

    /** TC-053.6: use a short, predictable five-second rewind and clamp at the start. */
    fun rewindTarget(currentPositionMs: Long): Long = FullscreenPlaybackPolicy.rewindTarget(currentPositionMs)

    /** TC-053.7: use a short, predictable five-second advance and clamp at the known duration. */
    fun forwardTarget(currentPositionMs: Long, durationMs: Long): Long =
        FullscreenPlaybackPolicy.forwardTarget(currentPositionMs, durationMs)

    /** TC-053.1 / TC-053.2: translate an accepted left/right gesture to a seek. */
    fun seekForSwipe(
        deltaX: Float,
        deltaY: Float,
        distanceThreshold: Float,
        currentPositionMs: Long,
        durationMs: Long
    ): Seek? {
        return FullscreenPlaybackPolicy.seekForSwipe(deltaX, deltaY, distanceThreshold, currentPositionMs, durationMs)
            ?.let { Seek(it.action.toMagnetAction(), it.targetMs) }
    }

    /** TC-053.3 / TC-053.4: a confirmed tap toggles the playback intent. */
    fun tap(isPlaying: Boolean): FullscreenPlaybackAction =
        FullscreenPlaybackPolicy.tap(isPlaying).toMagnetAction()

    private fun PlaybackGestureAction.toMagnetAction(): FullscreenPlaybackAction = when (this) {
        PlaybackGestureAction.REWIND -> FullscreenPlaybackAction.REWIND
        PlaybackGestureAction.FORWARD -> FullscreenPlaybackAction.FORWARD
        PlaybackGestureAction.PAUSE -> FullscreenPlaybackAction.PAUSE
        PlaybackGestureAction.PLAY -> FullscreenPlaybackAction.PLAY
        PlaybackGestureAction.NONE -> FullscreenPlaybackAction.NONE
    }
}
