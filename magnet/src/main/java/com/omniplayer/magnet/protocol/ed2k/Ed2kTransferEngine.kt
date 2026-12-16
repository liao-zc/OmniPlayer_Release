package com.omniplayer.magnet.protocol.ed2k

import android.content.Context
import com.omniplayer.magnet.ed2kbridge.ed2kbridge.Ed2kbridge
import com.omniplayer.magnet.ed2kbridge.ed2kbridge.Engine
import java.io.File

/** Process-wide eDonkey protocol engine. Torrent sessions remain owned by TorrentTasks. */
object Ed2kTransferEngine {
    @Volatile private var engine: Engine? = null
    @Volatile private var startupError: String = ""

    @Synchronized
    fun initialize(context: Context) {
        if (engine != null || startupError.isNotBlank()) return
        runCatching {
            File(context.filesDir, "ed2k-state").mkdirs()
            Ed2kbridge.newEngine(File(context.filesDir, "ed2k-state").absolutePath)
        }.onSuccess { engine = it }.onFailure { startupError = it.message.orEmpty() }
    }

    fun add(source: String, outputDirectory: File): String = requireEngine().add(source, outputDirectory.absolutePath)
    fun pause(hash: String) = requireEngine().pause(hash)
    fun resume(hash: String) = requireEngine().resume(hash)
    fun remove(hash: String, deleteFiles: Boolean) = requireEngine().remove(hash, deleteFiles)
    fun downloadedBytes(hash: String) = engine?.downloadedBytes(hash) ?: 0L
    fun downloadRate(hash: String) = engine?.downloadRate(hash)?.toInt() ?: 0
    fun peerCount(hash: String) = engine?.peerCount(hash)?.toInt() ?: 0
    fun isComplete(hash: String) = engine?.isComplete(hash) == true
    fun isPaused(hash: String) = engine?.isPaused(hash) == true
    fun isRangeReady(hash: String, start: Long, end: Long) = engine?.isRangeReady(hash, start, end) == true
    fun partSize() = engine?.partSize() ?: 0L
    fun error() = startupError
    fun bootstrapStatus() = engine?.bootstrapStatus().orEmpty()
    fun networkStatus() = engine?.networkStatus().orEmpty()
    fun startSearch(query: String) = requireEngine().startSearch(query)
    fun searchResults(): String = requireEngine().searchResults()
    fun stopSearch() = requireEngine().stopSearch()

    private fun requireEngine(): Engine = engine ?: error(startupError.ifBlank { "电驴下载引擎尚未启动" })
}
