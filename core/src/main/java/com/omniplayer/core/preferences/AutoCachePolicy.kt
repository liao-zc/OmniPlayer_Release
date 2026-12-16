package com.omniplayer.core

object AutoCachePolicy {
    const val RETAIN_AFTER_MS = 5 * 60 * 1_000L

    fun shouldRetain(effectivePlaybackMs: Long): Boolean = effectivePlaybackMs >= RETAIN_AFTER_MS
}
