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

    @Test fun containerStartupPrioritiesKeepOnlyAviTailReadsDeferred() {
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece(212, false, 212))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece(212, false, 213))
        assertFalse(CachePlaybackPolicy.prioritizeReadPiece(212, false, 221))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece(212, true, 221))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece(null, false, 221))
        assertTrue(CachePlaybackPolicy.isStartupTailRead(212, 221, 221))
        assertTrue(CachePlaybackPolicy.isStartupTailRead(212, 221, 220))
        assertFalse(CachePlaybackPolicy.isStartupTailRead(212, 221, 219))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece("movie.mp4", 212, false, 221))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece("movie.mkv", 212, false, 217))
        assertFalse(CachePlaybackPolicy.prioritizeReadPiece("movie.avi", 212, false, 221))
        assertTrue(CachePlaybackPolicy.prioritizeReadPiece("movie.avi", 212, false, 213))
        assertFalse(CachePlaybackPolicy.isStartupTailRead("movie.mp4", 212, 221, 221))
        assertTrue(CachePlaybackPolicy.isStartupTailRead("movie.avi", 212, 221, 221))
        assertEquals(213, CachePlaybackPolicy.aviStartupReadAheadPiece("movie.avi", 212, 221, 212))
        assertEquals(null, CachePlaybackPolicy.aviStartupReadAheadPiece("movie.mkv", 212, 221, 212))
        assertEquals(null, CachePlaybackPolicy.aviStartupReadAheadPiece("movie.avi", 212, 221, 213))
        assertEquals(null, CachePlaybackPolicy.aviStartupReadAheadPiece("movie.avi", 221, 221, 221))
        assertEquals(213, CachePlaybackPolicy.startupReadAheadPiece(212, 221, 212))
        assertEquals(null, CachePlaybackPolicy.startupReadAheadPiece(212, 221, 213))
        assertEquals(null, CachePlaybackPolicy.startupReadAheadPiece(221, 221, 221))
        assertEquals(null, CachePlaybackPolicy.startupReadAheadPiece(null, 221, 212))
        assertFalse(CachePlaybackPolicy.canStartAviStream(false, false, false))
        assertFalse(CachePlaybackPolicy.canStartAviStream(true, false, false))
        assertTrue(CachePlaybackPolicy.canStartAviStream(true, true, false))
        assertTrue(CachePlaybackPolicy.canStartAviStream(false, false, true))
    }
}
