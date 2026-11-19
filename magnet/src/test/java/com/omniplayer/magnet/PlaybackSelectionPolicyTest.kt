package com.omniplayer.magnet

import com.omniplayer.magnet.engine.PlaybackSelectionPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSelectionPolicyTest {
    @Test fun firstPlaybackSelectsRequestedFileForStreamOnlyTask() {
        assertEquals(
            setOf(1),
            PlaybackSelectionPolicy.selectedFilesAfterRequest(1, false, false, emptySet())
        )
    }

    @Test fun retriesPreserveExplicitMultiFileSelection() {
        val selected = setOf(0, 1)
        repeat(3) {
            assertEquals(
                selected,
                PlaybackSelectionPolicy.selectedFilesAfterRequest(0, false, false, selected)
            )
        }
    }

    @Test fun downloadAndRetainedCacheKeepTheirCurrentSelection() {
        val selected = setOf(0, 1)
        assertEquals(selected, PlaybackSelectionPolicy.selectedFilesAfterRequest(2, true, false, selected))
        assertEquals(selected, PlaybackSelectionPolicy.selectedFilesAfterRequest(2, false, true, selected))
    }

}
