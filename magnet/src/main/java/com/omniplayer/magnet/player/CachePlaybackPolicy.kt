package com.omniplayer.magnet

/** Select disk playback only after the complete file was piece-verified and persisted. */
object CachePlaybackPolicy {
    private fun isAvi(fileName: String): Boolean =
        fileName.substringAfterLast('.', "").lowercase() in setOf("avi", "divx")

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

    /** Keep AVI startup sequential, but urgently fetch every random-access read for other containers. */
    fun prioritizeReadPiece(fileName: String, startupRangeStart: Int?, frameRendered: Boolean, piece: Int): Boolean =
        if (isAvi(fileName)) prioritizeReadPiece(startupRangeStart, frameRendered, piece) else true

    /** Limit speculative startup-tail reads to AVI demuxers that probe the OpenDML index. */
    fun isStartupTailRead(fileName: String, startupRangeStart: Int?, startupRangeEnd: Int?, piece: Int): Boolean =
        isAvi(fileName) && isStartupTailRead(startupRangeStart, startupRangeEnd, piece)

    /** Periodic startup refresh must keep the demuxer's active read cursor. */
    fun startupRangeStart(firstPiece: Int, lastPiece: Int, currentStart: Int, preserveCurrent: Boolean): Int =
        if (preserveCurrent && currentStart in firstPiece..lastPiece) currentStart else firstPiece

    /** Keep one adjacent piece in flight as a small critical playback buffer. */
    fun startupReadAheadPiece(startupRangeStart: Int?, startupRangeEnd: Int?, piece: Int): Int? =
        if (startupRangeStart == piece && startupRangeEnd != null && piece < startupRangeEnd) piece + 1 else null

    /** Pipeline only the immediately following AVI piece; broad read-ahead scatters slow swarms. */
    fun aviStartupReadAheadPiece(fileName: String, startupStart: Int?, startupEnd: Int?, piece: Int): Int? =
        if (fileName.substringAfterLast('.', "").lowercase() in setOf("avi", "divx") &&
            startupReadAheadPiece(startupStart, startupEnd, piece) != null) piece + 1 else null

    /** Start AVI from verified startup data; never wait for full completion based on swarm speed. */
    fun canStartAviStream(metadataAvailable: Boolean, firstPieceVerified: Boolean, completeLocalCopyExists: Boolean): Boolean =
        completeLocalCopyExists || (metadataAvailable && firstPieceVerified)

}
