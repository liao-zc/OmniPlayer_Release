package com.omniplayer.magnet.engine

/** Pure task-state check used by download controls and task summaries. */
object TaskDownloadStatePolicy {
    fun isDownloading(
        download: Boolean,
        paused: Boolean,
        complete: Boolean,
        cancelled: Boolean,
        clearing: Boolean,
        stopping: Boolean,
        queued: Boolean
    ): Boolean = download && !paused && !complete && !cancelled && !clearing && !stopping && !queued
}
