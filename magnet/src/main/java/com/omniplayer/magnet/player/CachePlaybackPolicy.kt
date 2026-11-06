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

    /** Avoid starting legacy AVI when the swarm cannot sustain its measured media bitrate. */
    fun waitForAviDownloadToFinish(fileName: String, sizeBytes: Long, durationMs: Long, payloadBytesPerSecond: Int, completeLocalCopyExists: Boolean): Boolean {
        if (fileName.substringAfterLast('.', "").lowercase() !in setOf("avi", "divx") || completeLocalCopyExists) return false
        if (sizeBytes <= 0L || durationMs <= 0L || payloadBytesPerSecond <= 0) return true
        val requiredRate = sizeBytes.toDouble() * 1000.0 / durationMs.toDouble() * 1.2
        return payloadBytesPerSecond.toDouble() < requiredRate
    }

    /** Defer AVI's distant idx1 Range probe while the first sequential packets are being acquired. */
    fun deferAviIndexRange(fileName: String, startupPending: Boolean, rangeStart: Long, fileSize: Long): Boolean =
        startupPending && fileSize > 0L && fileName.substringAfterLast('.', "").lowercase() in setOf("avi", "divx") &&
            rangeStart >= (fileSize * 9L / 10L)
}
