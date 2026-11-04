package com.omniplayer.magnet.player

/** Visibility policy for the in-player fullscreen controls overlay. */
object FullscreenControlsPolicy {
    const val AUTO_HIDE_DELAY_MS = 5_000L
    fun shouldAutoHide(fullscreen: Boolean, floating: Boolean): Boolean = fullscreen && !floating
}
