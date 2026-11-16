package com.omniplayer.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPlaybackActivityMonitorTest {
    @Test
    fun recentMediaTrafficAndSystemAudioHoldRouteForCrossOriginPlayback() {
        val monitor = NetworkPlaybackActivityMonitor(mediaTrafficGraceMs = 90_000L)
        monitor.recordMediaRequest(now = 1_000L)

        assertTrue(monitor.shouldHoldRoute(systemAudioActive = true, now = 80_000L))
        assertFalse(monitor.shouldHoldRoute(systemAudioActive = false, now = 80_000L))
        assertFalse(monitor.shouldHoldRoute(systemAudioActive = true, now = 92_000L))
    }

    @Test
    fun aFalseSignalFromAnotherFrameDoesNotImmediatelyClearRecentPlayback() {
        val monitor = NetworkPlaybackActivityMonitor(pagePlaybackGraceMs = 20_000L)
        monitor.updatePagePlayback(isPlaying = true, now = 1_000L)
        monitor.updatePagePlayback(isPlaying = false, now = 2_000L)

        assertTrue(monitor.shouldHoldRoute(systemAudioActive = false, now = 15_000L))
        assertFalse(monitor.shouldHoldRoute(systemAudioActive = false, now = 22_000L))
    }

    @Test
    fun unrelatedSystemAudioWithoutRecentMediaTrafficDoesNotHoldRoutes() {
        val monitor = NetworkPlaybackActivityMonitor()

        assertFalse(monitor.shouldHoldRoute(systemAudioActive = true, now = 10_000L))
    }
}
