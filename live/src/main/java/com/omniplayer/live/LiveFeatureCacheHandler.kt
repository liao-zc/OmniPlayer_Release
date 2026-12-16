package com.omniplayer.live

import android.content.Context
import com.omniplayer.core.FeatureCacheHandler
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.directorySizeBytes
import com.omniplayer.core.ui.FeatureImageLoaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object LiveFeatureCacheHandler : FeatureCacheHandler {
    override val featureId: String = "live"
    override val title: String = "电视直播"

    override fun sizeBytes(context: Context): Long =
        FeatureDownloadDirectories.cacheDirectory(context, featureId).directorySizeBytes()

    override suspend fun clear(context: Context) {
        withContext(Dispatchers.IO) {
            FeatureImageLoaders.clear(context, featureId)
            val cache = FeatureDownloadDirectories.cacheDirectory(context, featureId)
            check(!cache.exists() || cache.deleteRecursively()) { "电视直播缓存清理失败" }
        }
    }
}
