package com.omniplayer.core.media

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadRateEstimatorTest {
    @Test fun hidesRatesWhenPausedStaleOrSampleTimestampIsInTheFuture() {
        assertEquals(2_000L, DownloadTaskEstimate.currentSpeed(2_000L, "downloading", 1_000L, 2_000L))
        assertEquals(0L, DownloadTaskEstimate.currentSpeed(2_000L, "paused", 1_000L, 2_000L))
        assertEquals(0L, DownloadTaskEstimate.currentSpeed(2_000L, "downloading", 1_000L, 3_501L))
        assertEquals(0L, DownloadTaskEstimate.currentSpeed(2_000L, "downloading", 3_000L, 2_000L))
    }

    @Test fun remainingTimeRoundsUpAndNeedsKnownRemainingBytesAndSpeed() {
        assertEquals(1L, DownloadTaskEstimate.remainingSeconds(101L, 100L, 100L))
        assertEquals(60L, DownloadTaskEstimate.remainingSeconds(6_000L, 0L, 100L))
        assertEquals(null, DownloadTaskEstimate.remainingSeconds(0L, 0L, 100L))
        assertEquals(null, DownloadTaskEstimate.remainingSeconds(100L, 100L, 100L))
        assertEquals(null, DownloadTaskEstimate.remainingSeconds(100L, 0L, 0L))
    }

    @Test fun reportsBytesPerSecondFromMonotonicProgress() {
        val estimator = DownloadRateEstimator()

        assertEquals(0L, estimator.addSample(1_000L, 0L).bytesPerSecond)
        assertEquals(1_000L, estimator.addSample(2_000L, 1_000L).bytesPerSecond)
        assertEquals(1_000L, estimator.addSample(3_000L, 2_000L).bytesPerSecond)
    }

    @Test fun clearsRateWhenTransferStops() {
        val estimator = DownloadRateEstimator()
        estimator.addSample(1_000L, 0L)
        estimator.addSample(2_000L, 2_000L)

        assertEquals(0L, estimator.estimate(4_501L).bytesPerSecond)
    }

    @Test fun resetsWindowWhenCountersRestartOrClockMovesBack() {
        val estimator = DownloadRateEstimator()
        estimator.addSample(2_000L, 2_000L)

        assertEquals(0L, estimator.addSample(3_000L, 100L).bytesPerSecond)
        assertEquals(0L, estimator.addSample(2_500L, 200L).bytesPerSecond)
        assertEquals(1_000L, estimator.addSample(3_500L, 1_200L).bytesPerSecond)
    }

    @Test fun reportsSmallPositiveTransfersWithoutRoundingToZero() {
        val estimator = DownloadRateEstimator()
        estimator.addSample(1_000L, 0L)

        assertEquals(1L, estimator.addSample(2_000L, 1L).bytesPerSecond)
    }
}
