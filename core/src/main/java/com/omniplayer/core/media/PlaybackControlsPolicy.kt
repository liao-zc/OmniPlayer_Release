package com.omniplayer.core.media

/** Shared visibility/timing rules for player overlays; features decide how to render the controls. */
object PlaybackControlsPolicy {
    const val FULLSCREEN_AUTO_HIDE_DELAY_MS = 2_000L
    const val VIDEO_AUTO_HIDE_DELAY_MS = 4_500L

    fun shouldAutoHideFullscreen(fullscreen: Boolean, floating: Boolean): Boolean = fullscreen && !floating

    fun shouldAutoHideVideo(playing: Boolean, floating: Boolean): Boolean = playing && !floating
}
