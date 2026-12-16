package com.omniplayer.magnet

import android.content.Context
import com.omniplayer.core.FeatureCacheHandler
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.directorySizeBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

object MagnetFeatureCacheHandler : FeatureCacheHandler {
    override val featureId: String = "magnet"
    override val title: String = "磁力播放"

    override fun sizeBytes(context: Context): Long =
        FeatureDownloadDirectories.cacheDirectory(context, featureId).directorySizeBytes()

    override suspend fun clear(context: Context) {
        withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            TorrentTasks.initialize(context.applicationContext)
            check(TorrentTasks.tasks.values.none { !it.download && it.viewers > 0 }) {
                "请先退出磁力播放器，再清除磁力缓存"
            }
            TorrentTasks.clear(download = false)
        }
        withTimeout(60_000L) {
            while (withContext(kotlinx.coroutines.Dispatchers.Main.immediate) { TorrentTasks.tasks.values.any { !it.download } }) delay(100L)
        }
        withContext(Dispatchers.IO) {
            val cache = FeatureDownloadDirectories.cacheDirectory(context, featureId)
            check(!cache.exists() || cache.deleteRecursively()) { "磁力播放缓存清理失败" }
        }
    }
}
