package com.omniplayer.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPlaybackActivityMonitorTest {
    @Test
    fun aFalseSignalFromAnotherFrameDoesNotImmediatelyClearRecentPlayback() {
        val monitor = NetworkPlaybackActivityMonitor(pagePlaybackGraceMs = 20_000L)
        monitor.updatePagePlayback(isPlaying = true, now = 1_000L)
        monitor.updatePagePlayback(isPlaying = false, now = 2_000L)

        assertTrue(monitor.shouldHoldRoute(now = 15_000L))
        assertFalse(monitor.shouldHoldRoute(now = 25_000L))
    }

    @Test
    fun aPlayingPageHoldsItsRouteUntilPlaybackStops() {
        val monitor = NetworkPlaybackActivityMonitor(pagePlaybackGraceMs = 20_000L)
        monitor.updatePagePlayback(isPlaying = true, now = 1_000L)
        monitor.updatePagePlayback(isPlaying = true, now = 19_000L)

        assertTrue(monitor.shouldHoldRoute(now = 19_000L))
        // Audio still playing must never be interrupted by a fixed hold window.
        assertTrue(monitor.shouldHoldRoute(now = 120_000L))

        monitor.updatePagePlayback(isPlaying = false, now = 121_000L)
        assertTrue(monitor.shouldHoldRoute(now = 130_000L))
        assertFalse(monitor.shouldHoldRoute(now = 150_000L))

        monitor.reset()
        monitor.updatePagePlayback(isPlaying = true, now = 151_000L)
        assertTrue(monitor.shouldHoldRoute(now = 152_000L))
    }

    @Test
    fun mainFrameIdleReportsDoNotClearPlaybackFromAPlayerIframe() {
        val monitor = NetworkPlaybackActivityMonitor(pagePlaybackGraceMs = 20_000L)
        // The real player lives in a cross-origin iframe; the main document
        // keeps reporting "not playing" because it cannot see that element.
        monitor.updateFramePlayback(frameId = "player-a", isPlaying = true, now = 1_000L)
        monitor.updatePagePlayback(isPlaying = false, now = 2_000L)
        monitor.updatePagePlayback(isPlaying = false, now = 60_000L)
        // The iframe reporter sends a heartbeat while its media element plays.
        monitor.updateFramePlayback(frameId = "player-a", isPlaying = true, now = 120_000L)

        assertTrue(monitor.shouldHoldRoute(now = 120_000L))

        monitor.updateFramePlayback(frameId = "player-a", isPlaying = false, now = 121_000L)
        assertTrue(monitor.shouldHoldRoute(now = 130_000L))
        assertFalse(monitor.shouldHoldRoute(now = 142_000L))
    }
}
