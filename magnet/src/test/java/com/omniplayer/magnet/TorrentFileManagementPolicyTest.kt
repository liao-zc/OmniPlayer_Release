package com.omniplayer.magnet

import com.omniplayer.magnet.engine.TorrentFileManagementPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentFileManagementPolicyTest {
    @Test fun checkedFileFollowsCurrentPlaybackBeforeDownloadSelection() {
        assertEquals(
            5,
            TorrentFileManagementPolicy.checkedPlaybackFileIndex(
                playingIndex = 5,
                pendingSelection = null,
                selectedFiles = setOf(0),
                playableVideoFiles = setOf(0, 5)
            )
        )
    }

    @Test fun pendingVideoSelectionOverridesPlaybackUntilApplied() {
        assertEquals(
            3,
            TorrentFileManagementPolicy.checkedPlaybackFileIndex(
                playingIndex = 5,
                pendingSelection = setOf(3),
                selectedFiles = setOf(0),
                playableVideoFiles = setOf(0, 3, 5)
            )
        )
    }

    @Test fun audioOrDeletedFileCannotShowAsCheckedVideo() {
        assertEquals(
            0,
            TorrentFileManagementPolicy.checkedPlaybackFileIndex(
                playingIndex = 4,
                pendingSelection = null,
                selectedFiles = setOf(0),
                playableVideoFiles = setOf(0)
            )
        )
    }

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

    @Test fun fileSpecificDeleteNeverDeletesWholeTorrentEvenWhenItIsTheOnlyKnownFile() {
        assertFalse(TorrentFileManagementPolicy.shouldDeleteWholeTask(fileSpecificRequest = true))
        assertTrue(TorrentFileManagementPolicy.shouldDeleteWholeTask(fileSpecificRequest = false))
    }
}
