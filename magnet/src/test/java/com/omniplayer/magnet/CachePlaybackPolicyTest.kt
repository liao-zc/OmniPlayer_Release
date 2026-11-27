package com.omniplayer.magnet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CachePlaybackPolicyTest {
    @Test fun periodicStartupRefreshKeepsTheDemuxerReadCursor() {
        assertEquals(88, CachePlaybackPolicy.startupRangeStart(10, 100, 88, preserveCurrent = true))
        assertEquals(10, CachePlaybackPolicy.startupRangeStart(10, 100, 88, preserveCurrent = false))
        assertEquals(10, CachePlaybackPolicy.startupRangeStart(10, 100, 8, preserveCurrent = true))
    }

    @Test fun seekSchedulingBoundsEstimatedTargetsUntilExactReadArrives() {
        assertEquals(listOf(9, 10, 11), CachePlaybackPolicy.seekCandidatePieces(10, 0, 20))
        assertEquals(listOf(0, 1), CachePlaybackPolicy.seekCandidatePieces(0, 0, 20))
        assertEquals(listOf(19, 20), CachePlaybackPolicy.seekCandidatePieces(20, 0, 20))
    }

    @Test fun startupReadAheadAdaptsToRateAndStaysInsideStartupRange() {
        assertEquals(1, CachePlaybackPolicy.startupReadAheadCount(4_000_000, 0))
        assertEquals(1, CachePlaybackPolicy.startupReadAheadCount(4_000_000, 1_000_000))
        assertEquals(2, CachePlaybackPolicy.startupReadAheadCount(4_000_000, 4_000_000))
        assertEquals(4, CachePlaybackPolicy.startupReadAheadCount(4_000_000, 20_000_000))
        assertEquals(listOf(11, 12), CachePlaybackPolicy.startupReadAheadPieces(10, 12, 10, 4))
        assertEquals(listOf(12), CachePlaybackPolicy.startupReadAheadPieces(10, 12, 11, 4))
    }

    @Test fun diskPlaybackRequiresCompleteVerifiedBytesAndExistingFile() {
        assertTrue(CachePlaybackPolicy.useVerifiedLocalFile(100, 100, true, 100))
        assertTrue(CachePlaybackPolicy.useVerifiedLocalFile(100, 140, true, 100))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(100, 99, true, 100))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(100, 0, true, 100))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(100, 100, false, 100))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(100, 100, true, 99))
        assertFalse(CachePlaybackPolicy.useVerifiedLocalFile(0, 0, true, Long.MAX_VALUE))
    }

    @Test fun failedStreamRetriesOnlyOnceFromCompleteLocalCopy() {
        assertTrue(CachePlaybackPolicy.retryFailedStreamFromLocalFile(false, true, false))
        assertFalse(CachePlaybackPolicy.retryFailedStreamFromLocalFile(true, true, false))
        assertFalse(CachePlaybackPolicy.retryFailedStreamFromLocalFile(false, false, false))
        assertFalse(CachePlaybackPolicy.retryFailedStreamFromLocalFile(false, true, true))
    }

    @Test fun completedStreamHandsOffOnlyWhenRequestedFileCanPlayLocally() {
        assertTrue(CachePlaybackPolicy.handoffCompletedStream(true, true, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(false, true, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, false, false, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, true, true, true))
        assertFalse(CachePlaybackPolicy.handoffCompletedStream(true, true, false, false))
    }

    @Test fun tailIndexPiecesTargetsTheFinalWindowAndClampsToFileStart() {
        val piece = 256L * 1024
        // The 4 MiB window is six pieces; the last window starts at piece 5.
        assertEquals(listOf(5, 6, 7, 8, 9, 10), CachePlaybackPolicy.tailIndexPieces(0, 10, piece))
        // A window smaller than one piece still yields exactly one piece.
        assertEquals(listOf(10), CachePlaybackPolicy.tailIndexPieces(0, 10, 8L * 1024 * 1024))
        // Never reaches before the first piece of a short file.
        assertEquals(listOf(0, 1, 2), CachePlaybackPolicy.tailIndexPieces(0, 2, piece))
        // Degenerate inputs produce no scheduling.
        assertEquals(emptyList<Int>(), CachePlaybackPolicy.tailIndexPieces(5, 4, piece))
        assertEquals(emptyList<Int>(), CachePlaybackPolicy.tailIndexPieces(0, 10, 0L))
    }

}