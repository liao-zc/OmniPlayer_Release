package com.omniplayer.media

import android.content.Context
import com.omniplayer.core.FeatureCacheHandler
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.directorySizeBytes
import com.omniplayer.core.ui.FeatureImageLoaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Cache accounting and cleanup shared by features that use the media pipeline. */
class MediaFeatureCacheHandler(
    override val featureId: String,
    override val title: String,
    private val extraCleanup: suspend (Context) -> Unit = {}
) : FeatureCacheHandler {
    override fun sizeBytes(context: Context): Long =
        FeatureDownloadDirectories.cacheDirectory(context, featureId).directorySizeBytes()

    override suspend fun clear(context: Context) {
        AdaptiveMediaDownload.checkFeatureCacheCanClear(featureId)
        withContext(Dispatchers.IO) {
            MediaDownloads.migrateLegacyAdaptiveDownloads(context, featureId)
            FeatureImageLoaders.clear(context, featureId)
            AdaptiveMediaDownload.clearFeatureCache(context, featureId)
            extraCleanup(context)
        }
    }
}
