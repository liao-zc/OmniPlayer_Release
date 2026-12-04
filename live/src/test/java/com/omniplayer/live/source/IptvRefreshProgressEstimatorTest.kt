package com.omniplayer.live.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IptvRefreshProgressEstimatorTest {
    @Test
    fun keepsEtaStableWhenProgressIsObservedAfterBackgroundWork() {
        val initial = IptvRefreshProgressRate(sampledAtElapsedMs = 1_000L, sampledChecked = 0)
        val sampled = IptvRefreshProgressEstimator.update(initial, checked = 100, nowElapsedMs = 2_000L)

        assertEquals(100.0, sampled.checksPerSecond, 0.001)
        assertEquals(
            9_000L,
            IptvRefreshProgressEstimator.remainingMs(sampled, checked = 100, total = 1_000, nowElapsedMs = 4_000L)
        )
    }

    @Test
    fun smoothsBurstsAndHidesEtaWhenNoRecentProgressSampleExists() {
        val initial = IptvRefreshProgressRate(sampledAtElapsedMs = 1_000L, sampledChecked = 0)
        val first = IptvRefreshProgressEstimator.update(initial, checked = 100, nowElapsedMs = 2_000L)
        val smoothed = IptvRefreshProgressEstimator.update(first, checked = 600, nowElapsedMs = 3_000L)

        assertEquals(200.0, smoothed.checksPerSecond, 0.001)
        assertNull(
            IptvRefreshProgressEstimator.remainingMs(
                smoothed,
                checked = 600,
                total = 1_000,
                nowElapsedMs = 8_001L
            )
        )
    }
}
