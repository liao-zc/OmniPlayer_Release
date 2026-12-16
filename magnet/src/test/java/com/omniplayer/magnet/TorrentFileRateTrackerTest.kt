package com.omniplayer.magnet

import com.omniplayer.magnet.engine.TorrentFileRateTracker
import com.omniplayer.magnet.model.TaskFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentFileRateTrackerTest {
    @Test fun estimatesEachFileSeparatelyInsteadOfUsingTorrentAggregateRate() {
        val tracker = TorrentFileRateTracker()
        tracker.update(1_000L, listOf(TaskFile(0, "one.mp4", 10_000L), TaskFile(1, "two.mp4", 10_000L)))

        val estimates = tracker.update(
            2_000L,
            listOf(TaskFile(0, "one.mp4", 10_000L, 2_000L), TaskFile(1, "two.mp4", 10_000L, 500L))
        )

        assertEquals(2_000L, estimates.getValue(0).bytesPerSecond)
        assertEquals(500L, estimates.getValue(1).bytesPerSecond)
    }

    @Test fun removesRatesForFilesNoLongerInMetadata() {
        val tracker = TorrentFileRateTracker()
        tracker.update(1_000L, listOf(TaskFile(0, "one.mp4", 10_000L)))

        assertTrue(tracker.update(1_500L, emptyList()).isEmpty())
    }
}
