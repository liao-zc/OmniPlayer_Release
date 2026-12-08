package com.omniplayer.live.source

import kotlin.math.roundToLong

data class IptvRefreshProgressRate(
    val checksPerSecond: Double = 0.0,
    val sampledAtElapsedMs: Long = 0L,
    val sampledChecked: Int = 0
)

/** Smooths ETA from recent progress so background time does not distort its rate. */
object IptvRefreshProgressEstimator {
    private const val MIN_SAMPLE_INTERVAL_MS = 8_000L
    private const val MAX_SAMPLE_AGE_MS = 15_000L
    private const val NEW_SAMPLE_WEIGHT = 0.25

    fun update(
        previous: IptvRefreshProgressRate,
        checked: Int,
        nowElapsedMs: Long
    ): IptvRefreshProgressRate {
        if (previous.sampledAtElapsedMs == 0L) {
            return previous.copy(sampledAtElapsedMs = nowElapsedMs, sampledChecked = checked)
        }
        val elapsedMs = nowElapsedMs - previous.sampledAtElapsedMs
        val completed = checked - previous.sampledChecked
        if (elapsedMs < MIN_SAMPLE_INTERVAL_MS || completed <= 0) return previous

        val sampleRate = completed * 1_000.0 / elapsedMs
        val smoothedRate = if (previous.checksPerSecond <= 0.0) sampleRate else {
            previous.checksPerSecond * (1.0 - NEW_SAMPLE_WEIGHT) + sampleRate * NEW_SAMPLE_WEIGHT
        }
        return IptvRefreshProgressRate(smoothedRate, nowElapsedMs, checked)
    }

    fun remainingMs(
        rate: IptvRefreshProgressRate,
        checked: Int,
        total: Int,
        nowElapsedMs: Long
    ): Long? {
        if (total <= checked || rate.checksPerSecond <= 0.0) return null
        if (nowElapsedMs - rate.sampledAtElapsedMs > MAX_SAMPLE_AGE_MS) return null
        return ((total - checked) / rate.checksPerSecond * 1_000.0)
            .roundToLong()
            .coerceAtLeast(1L)
    }
}
