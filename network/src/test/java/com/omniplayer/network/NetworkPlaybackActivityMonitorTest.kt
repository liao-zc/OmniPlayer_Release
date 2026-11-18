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
        assertFalse(monitor.shouldHoldRoute(now = 22_000L))
    }

    @Test
    fun aHiddenPageCannotHoldOneParserRouteIndefinitely() {
        val monitor = NetworkPlaybackActivityMonitor(maxRouteHoldMs = 20_000L)
        monitor.updatePagePlayback(isPlaying = true, now = 1_000L)
        monitor.updatePagePlayback(isPlaying = true, now = 19_000L)

        assertTrue(monitor.shouldHoldRoute(now = 19_000L))
        assertFalse(monitor.shouldHoldRoute(now = 22_000L))

        monitor.reset()
        monitor.updatePagePlayback(isPlaying = true, now = 23_000L)
        assertTrue(monitor.shouldHoldRoute(now = 24_000L))
    }
}
