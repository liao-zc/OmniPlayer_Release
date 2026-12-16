package com.omniplayer.network

import android.content.Context
import com.omniplayer.core.FeatureCacheHandler
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.directorySizeBytes
import com.omniplayer.core.ui.FeatureImageLoaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MediaFeatureCacheHandler(override val featureId: String) : FeatureCacheHandler {
    init { require(featureId == "movie" || featureId == "network") }

    override val title: String = if (featureId == "movie") "影视播放" else "网站播放"

    override fun sizeBytes(context: Context): Long =
        FeatureDownloadDirectories.cacheDirectory(context, featureId).directorySizeBytes()

    override suspend fun clear(context: Context) {
        NetworkAdaptiveDownload.checkFeatureCacheCanClear(featureId)
        withContext(Dispatchers.IO) {
            // Protect pre-migration adaptive downloads if the user clears cache before startup migration finishes.
            NetworkDownloads.migrateLegacyAdaptiveDownloads(context)
            FeatureImageLoaders.clear(context, featureId)
            if (featureId == "network") NetworkScriptLoader.clearDiskCache(context)
            NetworkAdaptiveDownload.clearFeatureCache(context, featureId)
        }
    }
}
