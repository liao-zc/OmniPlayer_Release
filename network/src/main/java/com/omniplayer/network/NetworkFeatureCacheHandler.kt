package com.omniplayer.network

import android.content.Context
import com.omniplayer.core.FeatureCacheHandler
import com.omniplayer.media.MediaFeatureCacheHandler

object NetworkFeatureCacheHandler : FeatureCacheHandler by MediaFeatureCacheHandler(
    "network", "网站播放", extraCleanup = { context -> NetworkScriptLoader.clearDiskCache(context) }
)
