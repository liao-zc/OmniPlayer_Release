package com.omniplayer.core.media

import java.util.ArrayDeque

data class DownloadRateEstimate(
    val bytesPerSecond: Long,
    val lastProgressAtElapsedMs: Long
)

object DownloadTaskEstimate {
    const val RATE_STALE_AFTER_MS = 2_500L

    fun currentSpeed(
        bytesPerSecond: Long,
        status: String,
        sampleAtElapsedMs: Long,
        nowElapsedMs: Long
    ): Long {
        val now = nowElapsedMs.coerceAtLeast(0L)
        return bytesPerSecond.takeIf {
            it > 0L && status == "downloading" && sampleAtElapsedMs > 0L &&
                now >= sampleAtElapsedMs && now - sampleAtElapsedMs <= RATE_STALE_AFTER_MS
        } ?: 0L
    }

    fun remainingSeconds(totalBytes: Long, downloadedBytes: Long, bytesPerSecond: Long): Long? {
        if (totalBytes <= 0L || bytesPerSecond <= 0L) return null
        val remainingBytes = (totalBytes - downloadedBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
        if (remainingBytes == 0L) return null
        return 1L + (remainingBytes - 1L) / bytesPerSecond
    }
}

/** Estimates payload speed from monotonic byte-count samples and drops idle rates. */
class DownloadRateEstimator(
    private val windowMs: Long = 3_000L,
    private val minimumWindowMs: Long = 1_000L,
    private val staleAfterMs: Long = 2_500L
) {
    private data class Sample(val elapsedMs: Long, val bytes: Long)

    private val samples = ArrayDeque<Sample>()
    private var lastProgressAtElapsedMs = 0L

    init {
        require(windowMs > 0L)
        require(minimumWindowMs in 1..windowMs)
        require(staleAfterMs > 0L)
    }

    fun addSample(elapsedMs: Long, bytes: Long): DownloadRateEstimate {
        val sample = Sample(elapsedMs.coerceAtLeast(0L), bytes.coerceAtLeast(0L))
        val previous = samples.lastOrNull()
        if (previous != null && (sample.elapsedMs < previous.elapsedMs || sample.bytes < previous.bytes)) {
            samples.clear()
            lastProgressAtElapsedMs = 0L
        }

        val baseline = samples.lastOrNull()
        if (baseline == null || sample.bytes > baseline.bytes) {
            lastProgressAtElapsedMs = sample.elapsedMs
        }
        samples.addLast(sample)
        val cutoff = sample.elapsedMs - windowMs
        while (samples.size > 2 && samples.elementAt(1).elapsedMs <= cutoff) samples.removeFirst()
        return estimate(sample.elapsedMs)
    }

    fun estimate(nowElapsedMs: Long): DownloadRateEstimate {
        val now = nowElapsedMs.coerceAtLeast(0L)
        val latest = samples.lastOrNull()
        val first = samples.firstOrNull()
        val span = if (latest != null && first != null) latest.elapsedMs - first.elapsedMs else 0L
        val byteDelta = if (latest != null && first != null) latest.bytes - first.bytes else 0L
        val rate = if (
            latest != null && span >= minimumWindowMs && byteDelta > 0L &&
            lastProgressAtElapsedMs > 0L && now >= lastProgressAtElapsedMs &&
            now - lastProgressAtElapsedMs <= staleAfterMs
        ) {
            (byteDelta.toDouble() * 1_000.0 / span).coerceAtMost(Long.MAX_VALUE.toDouble()).toLong()
        } else 0L
        return DownloadRateEstimate(rate, lastProgressAtElapsedMs)
    }
}
