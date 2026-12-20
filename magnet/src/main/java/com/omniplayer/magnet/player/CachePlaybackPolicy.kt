package com.omniplayer.magnet

/**
     * A saved resume point must never point past the media duration. LibVLC maps
     * such a seek into EOF; the demuxer then loses the duration and never renders
     * a frame, which a user experiences as "downloaded 100% but cannot play".
     */
object CachePlaybackPolicy {
    fun resumePosition(positionMs: Long, durationMs: Long): Long {
        if (positionMs <= 0L) return 0L
        if (durationMs <= 0L) return positionMs
        // Resuming in the last seconds only freezes on the final frame, and a
        // position recorded past the end (high-speed overshoot) makes LibVLC
        // seek into EOF and lose the duration entirely.
        return if (positionMs >= durationMs - 10_000L) 0L else positionMs.coerceAtMost(durationMs - 1_000L)
    }
    fun useVerifiedLocalFile(expectedSize: Long, verifiedBytes: Long, fileExists: Boolean, physicalBytes: Long): Boolean =
        expectedSize > 0 && verifiedBytes >= expectedSize && fileExists && physicalBytes >= expectedSize

    /** Recover a failed streaming decoder from the already verified complete file, once. */
    fun retryFailedStreamFromLocalFile(isAlreadyLocal: Boolean, completeLocalCopyExists: Boolean, alreadyRetried: Boolean): Boolean =
        !isAlreadyLocal && completeLocalCopyExists && !alreadyRetried

    /** Hand a live BT stream to its verified disk copy once the selected file is complete. */
    fun handoffCompletedStream(isStreaming: Boolean, isPlayingRequested: Boolean, isAlreadyLocal: Boolean, completeLocalCopyExists: Boolean): Boolean =
        isStreaming && isPlayingRequested && !isAlreadyLocal && completeLocalCopyExists

    /** Periodic startup refresh must keep the demuxer's active read cursor. */
    fun startupRangeStart(firstPiece: Int, lastPiece: Int, currentStart: Int, preserveCurrent: Boolean): Int =
        if (preserveCurrent && currentStart in firstPiece..lastPiece) currentStart else firstPiece

    /** Bound speculative reads to a short window sized by recent swarm throughput. */
    fun startupReadAheadCount(
        pieceLength: Long,
        payloadRateBytesPerSecond: Int,
        maxPieces: Int = 4,
        blockedReadMs: Long = 0L
    ): Int {
        if (blockedReadMs >= 2_500L) return 0
        if (pieceLength <= 0L || maxPieces <= 1 || payloadRateBytesPerSecond <= 0) return 1
        val targetBytes = payloadRateBytesPerSecond.toLong().coerceAtMost(Long.MAX_VALUE / 2) * 2L
        return ((targetBytes + pieceLength - 1L) / pieceLength).coerceIn(1L, maxPieces.toLong()).toInt()
    }

    fun startupReadAheadPieces(startupRangeStart: Int?, startupRangeEnd: Int?, piece: Int, count: Int): List<Int> {
        if (startupRangeStart == null || startupRangeEnd == null || piece !in startupRangeStart until startupRangeEnd || count <= 0) return emptyList()
        return (piece + 1..minOf(startupRangeEnd, piece + count)).toList()
    }

    /** Map a torrent-wide byte offset (file offset + local position) to its piece inside the file. */
    fun readPieceAt(absoluteOffset: Long, fileStart: Long, fileSize: Long, pieceLength: Long): Int? {
        if (fileSize <= 0L || pieceLength <= 0L) return null
        if (absoluteOffset !in fileStart until fileStart + fileSize) return null
        val firstPiece = (fileStart / pieceLength).toInt()
        val lastPiece = ((fileStart + fileSize - 1L) / pieceLength).toInt()
        return (absoluteOffset / pieceLength).toInt().coerceIn(firstPiece, lastPiece)
    }

    /** Seek time is only a byte estimate; prioritize nearby candidates until the demuxer gives its exact offset. */
    fun seekCandidatePieces(estimatedPiece: Int, firstPiece: Int, lastPiece: Int): List<Int> =
        (estimatedPiece - 1..estimatedPiece + 1).filter { it in firstPiece..lastPiece }

    /** Select the outer one percent at each end, rounded up to whole pieces. */
    fun outerPieces(firstPiece: Int, lastPiece: Int, fileSize: Long, pieceLength: Long): Sequence<Int> {
        if (firstPiece < 0 || lastPiece < firstPiece || fileSize <= 0 || pieceLength <= 0) return emptySequence()
        val windowBytes = (fileSize - 1) / 100 + 1
        val pieceCount = (windowBytes - 1) / pieceLength + 1
        val headEnd = (firstPiece + pieceCount - 1).coerceAtMost(lastPiece.toLong())
        val tailStart = maxOf(headEnd + 1, lastPiece - pieceCount + 1)
        return ((firstPiece.toLong()..headEnd).asSequence() +
            (tailStart..lastPiece.toLong()).asSequence()).map(Long::toInt)
    }

    /**
     * Pieces holding a container index stored at the end of the file
     * (MP4 moov after mdat, MKV cues/seekhead, AVI tail index). Fetching these
     * first lets the demuxer report a duration and build a seek map before the
     * head-to-tail sequential pass would otherwise reach them.
     */
    fun tailIndexPieces(firstPiece: Int, lastPiece: Int, pieceLength: Long, windowBytes: Long = 4L * 1024 * 1024, maxPieces: Int = 6): List<Int> {
        if (lastPiece < firstPiece || pieceLength <= 0L) return emptyList()
        val wanted = ((windowBytes + pieceLength - 1L) / pieceLength).toInt().coerceIn(1, maxPieces)
        val start = (lastPiece - wanted + 1).coerceAtLeast(firstPiece)
        return (start..lastPiece).toList()
    }

    /**
     * Where the mandatory index lives.
     * - HEAD  : only the head carries structure the demuxer needs (faststart MP4,
     *           FLV, MPEG-TS, ASF, unknown streams). Prioritize the head.
     * - TAIL  : the mandatory index trails the media (MP4 moov after mdat).
     *           Prioritize the tail.
     * - OTHER : the container keeps bookkeeping at both ends (Matroska Info +
     *           Cues, AVI headers + idx1). Prioritize both ends.
     * - UNKNOWN: head bytes are not on disk yet; retry later.
     */
    enum class IndexLocation { UNKNOWN, HEAD, TAIL, OTHER }

    data class IndexProbe(val location: IndexLocation, val tailStart: Long = -1L, val headEnd: Long = -1L)

    /**
     * Inspect the file head to locate the container index. The caller raises the
     * winning end to top priority so whatever the demuxer must read before it can
     * decode frame 1 (or seek) arrives first, independent of container family.
     */
    fun probeIndexLocation(head: ByteArray, headLength: Int, fileSize: Long): IndexProbe {
        val len = headLength.coerceAtMost(head.size)
        if (len < 8 || fileSize <= 0L) return IndexProbe(IndexLocation.UNKNOWN)
        val isIsoBmff = head[4].toInt() == 'f'.code && head[5].toInt() == 't'.code &&
            head[6].toInt() == 'y'.code && head[7].toInt() == 'p'.code
        val isEbml = (head[0].toInt() and 0xFF) == 0x1A && (head[1].toInt() and 0xFF) == 0x45 &&
            (head[2].toInt() and 0xFF) == 0xDF && (head[3].toInt() and 0xFF) == 0xA3
        val isAvi = len >= 12 && head[0].toInt() == 'R'.code && head[1].toInt() == 'I'.code &&
            head[2].toInt() == 'F'.code && head[3].toInt() == 'F'.code &&
            head[8].toInt() == 'A'.code && head[9].toInt() == 'V'.code && head[10].toInt() == 'I'.code
        // Matroska keeps Info/Tracks at the head but Cues at the tail; AVI keeps
        // its header at the head and idx1 at the tail. Prioritize both ends.
        if (isEbml || isAvi) return IndexProbe(IndexLocation.OTHER)
        if (isIsoBmff) return probeIsoBmff(head, len, fileSize)
        // FLV ("FLV"), MPEG-TS (0x47 sync) and ASF/WMV (GUID 30 26 B2 75) carry
        // everything the demuxer needs at the head and have no tail index.
        val isFlv = head[0].toInt() == 'F'.code && head[1].toInt() == 'L'.code && head[2].toInt() == 'V'.code
        val isTs = (head[0].toInt() and 0xFF) == 0x47
        val isAsf = (head[0].toInt() and 0xFF) == 0x30 && (head[1].toInt() and 0xFF) == 0x26 &&
            (head[2].toInt() and 0xFF) == 0xB2 && (head[3].toInt() and 0xFF) == 0x75
        if (isFlv || isTs || isAsf) return IndexProbe(IndexLocation.HEAD)
        // All-zero / unrecognised heads mean the pieces have not reached disk yet;
        // retry later rather than guessing. Anything else is a stream whose head
        // is mandatory, so head-first is the safe default.
        val blank = (0 until minOf(len, 16)).all { head[it].toInt() == 0 }
        return IndexProbe(if (blank) IndexLocation.UNKNOWN else IndexLocation.HEAD)
    }

    private fun probeIsoBmff(head: ByteArray, len: Int, fileSize: Long): IndexProbe {
        var offset = 0L
        while (offset + 8L <= len) {
            val at = offset.toInt()
            val size32 = readU32(head, at)
            val type = String(head, at + 4, 4, Charsets.US_ASCII)
            var headerSize = 8L
            val boxSize = when {
                size32 == 1L -> {
                    if (offset + 16L > len) return IndexProbe(IndexLocation.UNKNOWN)
                    headerSize = 16L
                    readU64(head, at + 8)
                }
                size32 == 0L -> fileSize - offset // extends to EOF
                else -> size32
            }
            if (boxSize < headerSize) return IndexProbe(IndexLocation.UNKNOWN)
            // moov before mdat = faststart: the whole atom sits at the head.
            if (type == "moov") return IndexProbe(IndexLocation.HEAD, headEnd = offset + boxSize)
            if (type == "mdat") {
                val tailStart = offset + boxSize
                return if (tailStart in 1 until fileSize) IndexProbe(IndexLocation.TAIL, tailStart)
                else IndexProbe(IndexLocation.HEAD)
            }
            offset += boxSize
        }
        // Head buffer ended before reaching moov/mdat; need more bytes.
        return IndexProbe(IndexLocation.UNKNOWN)
    }

    private fun readU32(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)

    private fun readU64(b: ByteArray, at: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (b[at + i].toLong() and 0xFF)
        return v
    }

}