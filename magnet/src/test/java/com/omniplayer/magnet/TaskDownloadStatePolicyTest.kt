package com.omniplayer.magnet

import com.omniplayer.magnet.engine.TaskDownloadStatePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskDownloadStatePolicyTest {
    @Test fun onlyActiveIncompleteDownloadTasksAreDownloading() {
        assertTrue(TaskDownloadStatePolicy.isDownloading(true, false, false, false, false, false, false))
        val inactiveStates = listOf(
            listOf(false, false, false, false, false, false, false),
            listOf(true, true, false, false, false, false, false),
            listOf(true, false, true, false, false, false, false),
            listOf(true, false, false, true, false, false, false),
            listOf(true, false, false, false, true, false, false),
            listOf(true, false, false, false, false, true, false),
            listOf(true, false, false, false, false, false, true)
        )
        inactiveStates.forEach { state ->
            assertFalse(
                TaskDownloadStatePolicy.isDownloading(
                    download = state[0],
                    paused = state[1],
                    complete = state[2],
                    cancelled = state[3],
                    clearing = state[4],
                    stopping = state[5],
                    queued = state[6]
                )
            )
        }
    }
}
