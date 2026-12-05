package com.omniplayer.magnet

import com.omniplayer.magnet.engine.TorrentFileManagementPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentFileManagementPolicyTest {
    @Test fun choosingAnotherFileDoesNotChangeRunningDownloadUntilApplied() {
        val changed = TorrentFileManagementPolicy.selectionRequest(
            isDownloading = true,
            committed = setOf(0),
            requested = setOf(1)
        )

        assertEquals(setOf(0), changed.committed)
        assertEquals(setOf(1), changed.pending)
    }

    @Test fun choosingAnotherFileAppliesImmediatelyWhenTaskIsIdle() {
        val changed = TorrentFileManagementPolicy.selectionRequest(
            isDownloading = false,
            committed = setOf(0, 1),
            requested = setOf(0)
        )

        assertEquals(setOf(0), changed.committed)
        assertEquals(null, changed.pending)
    }

    @Test fun deletingOneFileDoesNotDeleteTorrentWithOtherFiles() {
        assertFalse(TorrentFileManagementPolicy.shouldDeleteWholeTask(true, setOf(0, 1), setOf(0)))
        assertTrue(TorrentFileManagementPolicy.shouldDeleteWholeTask(true, setOf(0), setOf(0)))
        assertFalse(TorrentFileManagementPolicy.shouldDeleteWholeTask(true, emptySet(), setOf(0)))
        assertTrue(TorrentFileManagementPolicy.shouldDeleteWholeTask(false, setOf(0, 1), setOf(0)))
    }
}
