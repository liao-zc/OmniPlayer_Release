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

    @Test fun readPieceMapsTorrentWideOffsetWithoutCountingTheFileStartTwice() {
        val piece = 1_000L
        // Second file starts at byte 5_000 (piece 5) and has 4_000 bytes (pieces 5..8).
        assertEquals(5, CachePlaybackPolicy.readPieceAt(5_000, 5_000, 4_000, piece))
        assertEquals(6, CachePlaybackPolicy.readPieceAt(6_500, 5_000, 4_000, piece))
        assertEquals(8, CachePlaybackPolicy.readPieceAt(8_999, 5_000, 4_000, piece))
        // Offsets outside this file's range are rejected instead of double-shifted.
        assertEquals(null, CachePlaybackPolicy.readPieceAt(0, 5_000, 4_000, piece))
        assertEquals(null, CachePlaybackPolicy.readPieceAt(9_000, 5_000, 4_000, piece))
        assertEquals(null, CachePlaybackPolicy.readPieceAt(5_000, 5_000, 0, piece))
        assertEquals(null, CachePlaybackPolicy.readPieceAt(5_000, 5_000, 4_000, 0))
        // Shared piece spanning the boundary between two files resolves to that piece.
        assertEquals(2, CachePlaybackPolicy.readPieceAt(5_000, 5_000, 4_000, 2_000))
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
        assertEquals(0, CachePlaybackPolicy.startupReadAheadCount(4_000_000, 20_000_000, blockedReadMs = 2_500))
        assertEquals(listOf(11, 12), CachePlaybackPolicy.startupReadAheadPieces(10, 12, 10, 4))
        assertEquals(listOf(12), CachePlaybackPolicy.startupReadAheadPieces(10, 12, 11, 4))
    }

    @Test fun resumePositionRestartsWhenSavedPointIsBeyondOrAtTheEnd() {
        assertEquals(0L, CachePlaybackPolicy.resumePosition(0, 240_040))
        assertEquals(120_000L, CachePlaybackPolicy.resumePosition(120_000, 240_040))
        assertEquals(0L, CachePlaybackPolicy.resumePosition(253_965, 240_040))
        assertEquals(0L, CachePlaybackPolicy.resumePosition(235_000, 240_040))
        assertEquals(0L, CachePlaybackPolicy.resumePosition(239_000, 240_040))
        assertEquals(229_000L, CachePlaybackPolicy.resumePosition(229_000, 240_040))
        assertEquals(75_000L, CachePlaybackPolicy.resumePosition(75_000, 0))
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

    @Test fun outerPiecesRoundsUpAndDoesNotDuplicateOverlappingEdges() {
        assertEquals(listOf(10, 11, 109, 110), CachePlaybackPolicy.outerPieces(10, 110, 100_001, 1_000).toList())
        assertEquals(listOf(4, 5), CachePlaybackPolicy.outerPieces(4, 5, 1_500, 1_000).toList())
        assertEquals(listOf(4), CachePlaybackPolicy.outerPieces(4, 4, 50, 1_000).toList())
        assertEquals(emptyList<Int>(), CachePlaybackPolicy.outerPieces(4, 4, 0, 1_000).toList())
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

    @Test fun indexProbePinsTrailingMoovAndRecognisesFaststart() {
        // ftyp (16 bytes) then an 800-byte mdat: moov begins at 816 of 1000.
        val tailHead = box(16, "ftyp") + box(800, "mdat")
        val tail = CachePlaybackPolicy.probeIndexLocation(tailHead, tailHead.size, 1000)
        assertEquals(CachePlaybackPolicy.IndexLocation.TAIL, tail.location)
        assertEquals(816L, tail.tailStart)

        // moov before mdat is faststart: the index already sits at the head.
        val fastHead = box(16, "ftyp") + box(40, "moov") + box(800, "mdat")
        val fast = CachePlaybackPolicy.probeIndexLocation(fastHead, fastHead.size, 1000)
        assertEquals(CachePlaybackPolicy.IndexLocation.HEAD, fast.location)
        assertEquals(56L, fast.headEnd) // moov spans [16, 56)

        // An mdat that extends to EOF leaves nothing at the tail.
        val eofHead = box(16, "ftyp") + ByteArray(8).also { "mdat".toByteArray().copyInto(it, 4) }
        assertEquals(CachePlaybackPolicy.IndexLocation.HEAD,
            CachePlaybackPolicy.probeIndexLocation(eofHead, eofHead.size, 5000).location)
    }

    @Test fun indexProbeSendsHeadOnlyContainersToTheHeadNotTheTail() {
        val flv = "FLV".toByteArray() + ByteArray(16)
        assertEquals(CachePlaybackPolicy.IndexLocation.HEAD,
            CachePlaybackPolicy.probeIndexLocation(flv, flv.size, 1000).location)
        val ts = byteArrayOf(0x47) + ByteArray(187)
        assertEquals(CachePlaybackPolicy.IndexLocation.HEAD,
            CachePlaybackPolicy.probeIndexLocation(ts, ts.size, 1000).location)
        val asf = byteArrayOf(0x30, 0x26, 0xB2.toByte(), 0x75, 0, 0, 0, 0)
        assertEquals(CachePlaybackPolicy.IndexLocation.HEAD,
            CachePlaybackPolicy.probeIndexLocation(asf, asf.size, 1000).location)
    }

    @Test fun indexProbeUsesGenericWindowForMatroskaAviAndBlankHeads() {
        val ebml = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0)
        assertEquals(CachePlaybackPolicy.IndexLocation.OTHER,
            CachePlaybackPolicy.probeIndexLocation(ebml, ebml.size, 1000).location)

        val riff = "RIFF".toByteArray() + ByteArray(4) + "AVI ".toByteArray()
        assertEquals(CachePlaybackPolicy.IndexLocation.OTHER,
            CachePlaybackPolicy.probeIndexLocation(riff, riff.size, 1000).location)

        // Blank heads mean the pieces have not reached disk yet; retry later.
        assertEquals(CachePlaybackPolicy.IndexLocation.UNKNOWN,
            CachePlaybackPolicy.probeIndexLocation(ByteArray(64), 64, 1000).location)
        assertEquals(CachePlaybackPolicy.IndexLocation.UNKNOWN,
            CachePlaybackPolicy.probeIndexLocation(ByteArray(4), 4, 1000).location)
        assertEquals(CachePlaybackPolicy.IndexLocation.UNKNOWN,
            CachePlaybackPolicy.probeIndexLocation(ByteArray(64), 64, 0).location)
    }

    private fun box(size: Int, type: String): ByteArray {
        val b = ByteArray(size)
        b[0] = ((size ushr 24) and 0xFF).toByte()
        b[1] = ((size ushr 16) and 0xFF).toByte()
        b[2] = ((size ushr 8) and 0xFF).toByte()
        b[3] = (size and 0xFF).toByte()
        type.toByteArray(Charsets.US_ASCII).copyInto(b, 4)
        return b
    }

}