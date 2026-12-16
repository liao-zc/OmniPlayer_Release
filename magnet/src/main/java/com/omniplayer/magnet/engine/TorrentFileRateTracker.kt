package com.omniplayer.magnet.engine

import com.omniplayer.core.media.DownloadRateEstimate
import com.omniplayer.core.media.DownloadRateEstimator
import com.omniplayer.magnet.model.TaskFile

/** Tracks verified download speed independently for each file in one torrent. */
class TorrentFileRateTracker {
    private val estimators = mutableMapOf<Int, DownloadRateEstimator>()

    fun update(elapsedMs: Long, files: List<TaskFile>): Map<Int, DownloadRateEstimate> {
        val currentIndexes = files.mapTo(mutableSetOf()) { it.index }
        estimators.keys.retainAll(currentIndexes)
        return files.associate { file ->
            val estimator = estimators.getOrPut(file.index) { DownloadRateEstimator() }
            file.index to estimator.addSample(elapsedMs, file.done)
        }
    }
}
