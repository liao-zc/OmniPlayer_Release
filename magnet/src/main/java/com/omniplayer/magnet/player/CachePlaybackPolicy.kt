package com.omniplayer.magnet

/** Select disk playback only after the complete file was piece-verified and persisted. */
object CachePlaybackPolicy {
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
    fun startupReadAheadCount(pieceLength: Long, payloadRateBytesPerSecond: Int, maxPieces: Int = 4): Int {
        if (pieceLength <= 0L || maxPieces <= 1 || payloadRateBytesPerSecond <= 0) return 1
        val targetBytes = payloadRateBytesPerSecond.toLong().coerceAtMost(Long.MAX_VALUE / 2) * 2L
        return ((targetBytes + pieceLength - 1L) / pieceLength).coerceIn(1L, maxPieces.toLong()).toInt()
    }

    fun startupReadAheadPieces(startupRangeStart: Int?, startupRangeEnd: Int?, piece: Int, count: Int): List<Int> {
        if (startupRangeStart == null || startupRangeEnd == null || piece !in startupRangeStart until startupRangeEnd || count <= 0) return emptyList()
        return (piece + 1..minOf(startupRangeEnd, piece + count)).toList()
    }

    /** Seek time is only a byte estimate; prioritize nearby candidates until the demuxer gives its exact offset. */
    fun seekCandidatePieces(estimatedPiece: Int, firstPiece: Int, lastPiece: Int): List<Int> =
        (estimatedPiece - 1..estimatedPiece + 1).filter { it in firstPiece..lastPiece }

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

}