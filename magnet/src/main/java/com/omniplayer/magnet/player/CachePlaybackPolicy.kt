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

    /** AVI index/tail probes must not outrank sequential startup pieces before a frame renders. */
    fun prioritizeReadPiece(startupRangeStart: Int?, frameRendered: Boolean, piece: Int): Boolean =
        startupRangeStart == null || frameRendered || piece <= startupRangeStart + 1

    /** AVI readers need the final index piece before their first decoded frame. */
    fun isStartupTailRead(startupRangeStart: Int?, startupRangeEnd: Int?, piece: Int): Boolean =
        startupRangeStart != null && startupRangeEnd != null && piece > startupRangeStart + 1 && piece >= startupRangeEnd - 1

    /** Pipeline only the immediately following AVI piece; broad read-ahead scatters slow swarms. */
    fun aviStartupReadAheadPiece(fileName: String, startupStart: Int?, startupEnd: Int?, piece: Int): Int? =
        if (fileName.substringAfterLast('.', "").lowercase() in setOf("avi", "divx") &&
            startupStart != null && startupEnd != null && piece == startupStart && piece + 1 <= startupEnd) piece + 1 else null

    /** Start AVI from verified startup data; never wait for full completion based on swarm speed. */
    fun canStartAviStream(metadataAvailable: Boolean, firstPieceVerified: Boolean, completeLocalCopyExists: Boolean): Boolean =
        completeLocalCopyExists || (metadataAvailable && firstPieceVerified)

    /**
     * Defer speculative end-of-file index/cue probes for every container until
     * the first frame is rendered. A blocked tail request can otherwise occupy
     * the loopback stream workers and strand sequential startup data.
     */
    fun deferStartupTailRange(startupPending: Boolean, rangeStart: Long, fileSize: Long): Boolean =
        startupPending && fileSize > 0L && rangeStart >= (fileSize * 9L / 10L)

    /** Kept as a source-compatible alias for existing AVI regression callers. */
    fun deferAviIndexRange(fileName: String, startupPending: Boolean, rangeStart: Long, fileSize: Long): Boolean =
        startupPending && fileName.substringAfterLast('.', "").lowercase() in setOf("avi", "divx") &&
            deferStartupTailRange(startupPending, rangeStart, fileSize)
}
