package com.omniplayer.magnet

import com.omniplayer.magnet.model.*
import com.omniplayer.core.*
/** Downloads and cache/playback tasks never consume each other's slots. */
object TaskLanePolicy {
    const val NO_DATA_WARNING_AFTER_MS = 180_000L

    fun shouldWarnUnplayable(
        hasMetadata: Boolean,
        requestedVideo: Boolean,
        hasVerifiedBytes: Boolean,
        payloadBytes: Long,
        peerCount: Int,
        metadataAgeMs: Long,
        explicitDownload: Boolean = false
    ) = !explicitDownload && hasMetadata && requestedVideo && !hasVerifiedBytes &&
        payloadBytes <= 0L && peerCount == 0 && metadataAgeMs >= NO_DATA_WARNING_AFTER_MS

    fun shouldFallbackToEd2k(
        viewerCount: Int,
        noProgressAgeMs: Long
    ) = viewerCount > 0 && noProgressAgeMs >= NO_DATA_WARNING_AFTER_MS

    fun active(task: TorrentTask) = (task.engine != null || task.job?.isActive == true) &&
        !task.queued && !task.paused && !task.complete && !task.cancelled && task.unplayableReason.isBlank()
    fun playbackPriority(task: TorrentTask) = task.viewers > 0 && !task.playbackFailed && !task.paused && !task.cancelled
    fun activeCount(tasks: Collection<TorrentTask>, download: Boolean) =
        tasks.count { it.download == download && active(it) }

    fun canDispatchQueued(activeCount: Int, limit: Int, complete: Boolean) =
        complete || activeCount < limit

    /** Earliest explicit download click wins; fall back to start time for legacy rows. */
    fun downloadOrder(task: TorrentTask): Long = if (task.downloadCreatedAt > 0L) task.downloadCreatedAt else task.startedAt

    /**
     * Dispatch order inside one lane: a currently playing task always ranks first,
     * then explicit downloads in click order (earliest first) or caches by least
     * recent use. The firm requirement is that playback outranks every download.
     */
    fun dispatchOrder(download: Boolean): Comparator<TorrentTask> = Comparator { a, b ->
        val pa = playbackPriority(a)
        val pb = playbackPriority(b)
        if (pa != pb) return@Comparator if (pa) -1 else 1
        if (download) downloadOrder(a).compareTo(downloadOrder(b)) else a.lastUsed.compareTo(b.lastUsed)
    }
}
