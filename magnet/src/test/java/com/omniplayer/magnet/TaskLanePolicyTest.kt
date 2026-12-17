package com.omniplayer.magnet

import com.omniplayer.magnet.model.TaskFile
import com.omniplayer.magnet.model.TorrentTask
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TaskLanePolicyTest {
    private fun task(download: Boolean, index: Int) =
        TorrentTask("lane-$download-$index", "magnet:?xt=urn:btih:2362347540B27D8A4142AF2BBE0A071F26A3B7A1",
            "Task $index", File("build/test-tasks/$index"), download).apply {
            files = listOf(TaskFile(0, "episode.mkv", 1_024))
            queued = false
            job = Job()
        }

    @Test fun cacheAndPlaybackNeverConsumeDownloadSlots() {
        val tasks = (0 until 5).map { task(true, it) } + (0 until 10).map { task(false, it) }
        try {
            assertEquals(5, TaskLanePolicy.activeCount(tasks, true))
            assertEquals(10, TaskLanePolicy.activeCount(tasks, false))
            tasks.last().queued = true
            assertEquals(5, TaskLanePolicy.activeCount(tasks, true))
            assertEquals(9, TaskLanePolicy.activeCount(tasks, false))
        } finally {
            tasks.forEach { it.job?.cancel() }
        }
    }

    @Test fun pausedCompletedAndCancelledTasksDoNotConsumeSlots() {
        val tasks = (0 until 5).map { task(true, it) }
        try {
            tasks[0].paused = true
            tasks[1].complete = true
            tasks[2].cancelled = true
            assertEquals(2, TaskLanePolicy.activeCount(tasks, true))
        } finally {
            tasks.forEach { it.job?.cancel() }
        }
    }

    @Test fun queuedEd2kTransferWaitsForSharedDownloadSlotThenResumes() {
        val transfer = task(true, 100).apply { engine = null; queued = true }
        try {
            assertEquals(0, TaskLanePolicy.activeCount(listOf(transfer), true))
            assertFalse(TaskLanePolicy.canDispatchQueued(2, 2, complete = false))
            assertTrue(TaskLanePolicy.canDispatchQueued(1, 2, complete = false))
            assertTrue(TaskLanePolicy.canDispatchQueued(2, 2, complete = true))
        } finally {
            transfer.job?.cancel()
        }
    }

    @Test fun activePlaybackGetsPriorityUntilPlaybackFailsOrPauses() {
        val playing = task(false, 99).apply { viewers = 1 }
        try {
            assertTrue(TaskLanePolicy.playbackPriority(playing))
            playing.playbackFailed = true
            assertFalse(TaskLanePolicy.playbackPriority(playing))
            playing.playbackFailed = false
            playing.paused = true
            assertFalse(TaskLanePolicy.playbackPriority(playing))
        } finally {
            playing.job?.cancel()
        }
    }

    @Test fun noDataWarningRequiresAStalledPublicTaskWithNoPeersOrVerifiedBytes() {
        val threshold = TaskLanePolicy.NO_DATA_WARNING_AFTER_MS
        assertFalse(TaskLanePolicy.shouldWarnUnplayable(false, true, false, 0, 0, threshold))
        assertFalse(TaskLanePolicy.shouldWarnUnplayable(true, false, false, 0, 0, threshold))
        assertFalse(TaskLanePolicy.shouldWarnUnplayable(true, true, true, 0, 0, threshold))
        assertFalse(TaskLanePolicy.shouldWarnUnplayable(true, true, false, 1, 0, threshold))
        assertFalse(TaskLanePolicy.shouldWarnUnplayable(true, true, false, 0, 1, threshold))
        assertFalse(TaskLanePolicy.shouldWarnUnplayable(true, true, false, 0, 0, threshold - 1))
        assertTrue(TaskLanePolicy.shouldWarnUnplayable(true, true, false, 0, 0, threshold))
        assertFalse(TaskLanePolicy.shouldWarnUnplayable(true, true, false, 0, 0, threshold, explicitDownload = true))
    }
}
