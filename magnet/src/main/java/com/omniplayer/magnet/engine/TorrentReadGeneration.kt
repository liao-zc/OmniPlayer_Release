package com.omniplayer.magnet

import java.util.concurrent.atomic.AtomicLong

/** Marks byte-range reads that became obsolete after an explicit player seek. */
internal class TorrentReadGeneration {
    private val value = AtomicLong(0L)

    fun capture(): Long = value.get()

    fun advance(): Long = value.incrementAndGet()

    fun isCurrent(requestGeneration: Long): Boolean = requestGeneration == value.get()
}
