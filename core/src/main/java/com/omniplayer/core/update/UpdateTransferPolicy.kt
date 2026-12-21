package com.omniplayer.core

import com.omniplayer.core.media.MediaTransferRetry

/** Validates HTTP range responses before bytes are appended to an update package. */
object UpdateTransferPolicy {
    private const val PROGRESS_INTERVAL_MS = 500L

    fun shouldPublishProgress(nowMs: Long, lastPublishedMs: Long): Boolean =
        nowMs - lastPublishedMs >= PROGRESS_INTERVAL_MS

    data class ResponsePlan(val writeOffset: Long, val totalBytes: Long, val restartFromZero: Boolean = false)

    fun resolvedTotal(responseTotal: Long, knownTotal: Long): Long = responseTotal.takeIf { it > 0L } ?: knownTotal

    fun preserveActiveDownload(sameAsset: Boolean, state: String?): Boolean = sameAsset && state == "downloading"

    fun plan(statusCode: Int, requestedOffset: Long, contentRange: String?, contentLength: Long): ResponsePlan {
        require(requestedOffset >= 0L)
        if (statusCode == 200) return ResponsePlan(writeOffset = 0L, totalBytes = contentLength)
        require(statusCode == 206) { "服务器返回状态 $statusCode" }
        val range = Regex("(?i)^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$").matchEntire(contentRange.orEmpty().trim())
            ?: return ResponsePlan(0L, 0L, restartFromZero = true)
        val start = range.groupValues[1].toLongOrNull() ?: return ResponsePlan(0L, 0L, restartFromZero = true)
        val end = range.groupValues[2].toLongOrNull() ?: return ResponsePlan(0L, 0L, restartFromZero = true)
        val total = range.groupValues[3].toLongOrNull() ?: -1L
        if (start != requestedOffset || end < start || (total >= 0L && end >= total)) {
            return ResponsePlan(0L, 0L, restartFromZero = true)
        }
        val resolvedTotal = if (total >= 0L) total else if (contentLength >= 0L) start + contentLength else -1L
        return ResponsePlan(start, resolvedTotal)
    }

    fun isRetryableStatus(statusCode: Int): Boolean = MediaTransferRetry.isRetryableStatus(statusCode)

    fun isSha256(value: String?): Boolean = value?.matches(Regex("(?i)[a-f0-9]{64}")) == true
}
