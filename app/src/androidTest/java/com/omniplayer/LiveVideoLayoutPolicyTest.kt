package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.live.LiveVideoLayoutPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveVideoLayoutPolicyTest {
    @Test fun wideLandscapeFitsLetterboxedVideoWithoutExtendingControlBounds() {
        val bounds = LiveVideoLayoutPolicy.fit(960f, 432f, 16f / 9f)
        assertEquals(768f, bounds.width, .01f)
        assertEquals(432f, bounds.height, .01f)
        assertTrue(bounds.width <= 960f && bounds.height <= 432f)
    }

    @Test fun tallerLandscapeUsesAvailableWidthAndPreservesVideoRatio() {
        val bounds = LiveVideoLayoutPolicy.fit(800f, 600f, 4f / 3f)
        assertEquals(800f, bounds.width, .01f)
        assertEquals(600f, bounds.height, .01f)
        assertEquals(4f / 3f, bounds.width / bounds.height, .01f)
    }

    @Test fun invalidTrackRatioFallsBackToSixteenByNine() {
        val bounds = LiveVideoLayoutPolicy.fit(960f, 432f, Float.NaN)
        assertEquals(768f, bounds.width, .01f)
        assertEquals(432f, bounds.height, .01f)
    }
}
