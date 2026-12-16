package com.omniplayer.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FullscreenPlaybackPolicyTest {
    @Test
    fun horizontalSwipesUseSharedFiveSecondSeekAndClampToMediaBounds() {
        assertEquals(
            FullscreenPlaybackPolicy.Seek(PlaybackGestureAction.REWIND, 55_000L),
            FullscreenPlaybackPolicy.seekForSwipe(-240f, 10f, 80f, 60_000L, 120_000L)
        )
        assertEquals(
            FullscreenPlaybackPolicy.Seek(PlaybackGestureAction.FORWARD, 120_000L),
            FullscreenPlaybackPolicy.seekForSwipe(240f, 10f, 80f, 118_000L, 120_000L)
        )
        assertNull(FullscreenPlaybackPolicy.seekForSwipe(40f, 0f, 80f, 60_000L, 120_000L))
    }

    @Test
    fun tapActionMatchesCurrentPlaybackState() {
        assertEquals(PlaybackGestureAction.PAUSE, FullscreenPlaybackPolicy.tap(isPlaying = true))
        assertEquals(PlaybackGestureAction.PLAY, FullscreenPlaybackPolicy.tap(isPlaying = false))
    }
}
