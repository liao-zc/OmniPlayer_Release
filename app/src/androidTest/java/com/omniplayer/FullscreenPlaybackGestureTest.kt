package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.magnet.FullscreenPlaybackAction
import com.omniplayer.magnet.FullscreenPlaybackGesture
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullscreenPlaybackGestureTest {
    @Test fun tc053_1_swipeLeftRewinds() {
        val seek = FullscreenPlaybackGesture.seekForSwipe(-240f, 12f, 80f, 60_000L, 120_000L)
        assertEquals(FullscreenPlaybackAction.REWIND, seek?.action)
        assertEquals(55_000L, seek?.targetMs)
    }

    @Test fun tc053_2_swipeRightForwards() {
        val seek = FullscreenPlaybackGesture.seekForSwipe(240f, -12f, 80f, 60_000L, 120_000L)
        assertEquals(FullscreenPlaybackAction.FORWARD, seek?.action)
        assertEquals(65_000L, seek?.targetMs)
    }

    @Test fun tc053_3_tapWhilePlayingPauses() {
        assertEquals(FullscreenPlaybackAction.PAUSE, FullscreenPlaybackGesture.tap(isPlaying = true))
    }

    @Test fun tc053_4_tapWhilePausedResumes() {
        assertEquals(FullscreenPlaybackAction.PLAY, FullscreenPlaybackGesture.tap(isPlaying = false))
    }

    @Test fun tc053_5_shortOrVerticalSwipeDoesNotSeek() {
        assertEquals(false, FullscreenPlaybackGesture.isHorizontalSwipe(-30f, 0f, 80f))
        assertEquals(false, FullscreenPlaybackGesture.isHorizontalSwipe(180f, 170f, 80f))
        assertEquals(null, FullscreenPlaybackGesture.seekForSwipe(180f, 170f, 80f, 60_000L, 120_000L))
    }

    @Test fun tc053_6_rewindClampsAtVideoStart() {
        assertEquals(0L, FullscreenPlaybackGesture.rewindTarget(5_000L))
    }

    @Test fun tc053_7_forwardClampsAtVideoEnd() {
        assertEquals(120_000L, FullscreenPlaybackGesture.forwardTarget(118_000L, 120_000L))
    }

    @Test fun tc053_8_forwardUsesFiveSecondStep() {
        assertEquals(65_000L, FullscreenPlaybackGesture.forwardTarget(60_000L, 120_000L))
    }

    @Test fun tc053_9_rewindUsesFiveSecondStep() {
        assertEquals(55_000L, FullscreenPlaybackGesture.rewindTarget(60_000L))
    }
}
