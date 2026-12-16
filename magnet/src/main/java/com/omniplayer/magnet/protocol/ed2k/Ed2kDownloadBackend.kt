package com.omniplayer.magnet.protocol.ed2k

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class Ed2kTransferSample(
    val downloadedBytes: Long,
    val downloadRate: Int,
    val peers: Int,
    val complete: Boolean
)

/** eD2k lifecycle and verified-range operations. It has no dependency on BT task or session types. */
object Ed2kDownloadBackend {
    fun initialize(context: Context) = Ed2kTransferEngine.initialize(context)

    fun parse(source: String): Ed2kLink? = Ed2kLink.parse(source)

    suspend fun download(
        link: Ed2kLink,
        outputDirectory: File,
        shouldContinue: () -> Boolean,
        onSample: (Ed2kTransferSample) -> Unit
    ) {
        outputDirectory.mkdirs()
        withContext(Dispatchers.IO) { Ed2kTransferEngine.add(link.canonicalUri, outputDirectory) }
        while (shouldContinue()) {
            delay(500)
            val sample = withContext(Dispatchers.IO) {
                Ed2kTransferSample(
                    downloadedBytes = Ed2kTransferEngine.downloadedBytes(link.hash),
                    downloadRate = Ed2kTransferEngine.downloadRate(link.hash),
                    peers = Ed2kTransferEngine.peerCount(link.hash),
                    complete = Ed2kTransferEngine.isComplete(link.hash)
                )
            }
            onSample(sample)
            if (sample.complete) break
        }
    }

    fun pause(link: Ed2kLink) = Ed2kTransferEngine.pause(link.hash)
    fun resume(link: Ed2kLink) = Ed2kTransferEngine.resume(link.hash)
    fun remove(link: Ed2kLink, deleteFiles: Boolean) = Ed2kTransferEngine.remove(link.hash, deleteFiles)
    fun downloadedBytes(link: Ed2kLink) = Ed2kTransferEngine.downloadedBytes(link.hash)

    fun verifiedRanges(link: Ed2kLink, fileSize: Long): List<LongRange> {
        val partSize = Ed2kTransferEngine.partSize().takeIf { it > 0L } ?: return emptyList()
        return buildList {
            var start = 0L
            while (start < fileSize) {
                val endExclusive = minOf(fileSize, start + partSize)
                if (Ed2kTransferEngine.isRangeReady(link.hash, start, endExclusive - 1L)) {
                    add(start until endExclusive)
                }
                start = endExclusive
            }
        }
    }

    fun isRangeReady(link: Ed2kLink, start: Long, endInclusive: Long): Boolean =
        Ed2kTransferEngine.isRangeReady(link.hash, start, endInclusive)
}
