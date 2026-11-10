package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.core.media.FullscreenPlaybackPolicy
import com.omniplayer.core.media.PlaybackGestureAction
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullscreenPlaybackGestureTest {
    @Test fun tc053_1_swipeLeftRewinds() {
        val seek = FullscreenPlaybackPolicy.seekForSwipe(-240f, 12f, 80f, 60_000L, 120_000L)
        assertEquals(PlaybackGestureAction.REWIND, seek?.action)
        assertEquals(55_000L, seek?.targetMs)
    }

    @Test fun tc053_2_swipeRightForwards() {
        val seek = FullscreenPlaybackPolicy.seekForSwipe(240f, -12f, 80f, 60_000L, 120_000L)
        assertEquals(PlaybackGestureAction.FORWARD, seek?.action)
        assertEquals(65_000L, seek?.targetMs)
    }

    @Test fun tc053_3_tapWhilePlayingPauses() {
        assertEquals(PlaybackGestureAction.PAUSE, FullscreenPlaybackPolicy.tap(isPlaying = true))
    }

    @Test fun tc053_4_tapWhilePausedResumes() {
        assertEquals(PlaybackGestureAction.PLAY, FullscreenPlaybackPolicy.tap(isPlaying = false))
    }

    @Test fun tc053_5_shortOrVerticalSwipeDoesNotSeek() {
        assertEquals(false, FullscreenPlaybackPolicy.isHorizontalSwipe(-30f, 0f, 80f))
        assertEquals(false, FullscreenPlaybackPolicy.isHorizontalSwipe(180f, 170f, 80f))
        assertEquals(null, FullscreenPlaybackPolicy.seekForSwipe(180f, 170f, 80f, 60_000L, 120_000L))
    }

    @Test fun tc053_6_rewindClampsAtVideoStart() {
        assertEquals(0L, FullscreenPlaybackPolicy.rewindTarget(5_000L))
    }

    @Test fun tc053_7_forwardClampsAtVideoEnd() {
        assertEquals(120_000L, FullscreenPlaybackPolicy.forwardTarget(118_000L, 120_000L))
    }

    @Test fun tc053_8_forwardUsesFiveSecondStep() {
        assertEquals(65_000L, FullscreenPlaybackPolicy.forwardTarget(60_000L, 120_000L))
    }

    @Test fun tc053_9_rewindUsesFiveSecondStep() {
        assertEquals(55_000L, FullscreenPlaybackPolicy.rewindTarget(60_000L))
    }
}