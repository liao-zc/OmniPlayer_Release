package com.omniplayer.magnet.player

import com.omniplayer.core.media.PlaybackControlsPolicy

/** Visibility policy for the in-player fullscreen controls overlay. */
object FullscreenControlsPolicy {
    const val AUTO_HIDE_DELAY_MS = PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS
    fun shouldAutoHide(fullscreen: Boolean, floating: Boolean): Boolean =
        PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen, floating)
}
