package com.omniplayer.live.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IptvRefreshProgressEstimatorTest {
    @Test
    fun waitsForLongerWindowBeforeEstimatingRefreshRate() {
        val initial = IptvRefreshProgressRate(sampledAtElapsedMs = 1_000L, sampledChecked = 0)
        val early = IptvRefreshProgressEstimator.update(initial, checked = 100, nowElapsedMs = 8_999L)
        assertEquals(0.0, early.checksPerSecond, 0.001)

        val sampled = IptvRefreshProgressEstimator.update(initial, checked = 100, nowElapsedMs = 9_000L)
        assertEquals(12.5, sampled.checksPerSecond, 0.001)
        assertEquals(
            72_000L,
            IptvRefreshProgressEstimator.remainingMs(sampled, checked = 100, total = 1_000, nowElapsedMs = 10_000L)
        )
    }

    @Test
    fun smoothsBurstChangesAndHidesEtaWhenProgressSampleIsStale() {
        val initial = IptvRefreshProgressRate(sampledAtElapsedMs = 1_000L, sampledChecked = 0)
        val first = IptvRefreshProgressEstimator.update(initial, checked = 100, nowElapsedMs = 9_000L)
        val smoothed = IptvRefreshProgressEstimator.update(first, checked = 600, nowElapsedMs = 17_000L)

        assertEquals(25.0, smoothed.checksPerSecond, 0.001)
        assertEquals(
            16_000L,
            IptvRefreshProgressEstimator.remainingMs(smoothed, checked = 600, total = 1_000, nowElapsedMs = 18_000L)
        )
        assertNull(
            IptvRefreshProgressEstimator.remainingMs(
                smoothed,
                checked = 600,
                total = 1_000,
                nowElapsedMs = 32_001L
            )
        )
    }
}
