package com.omniplayer.movie

import android.content.Context
import com.omniplayer.core.FeatureCacheHandler
import com.omniplayer.media.MediaFeatureCacheHandler

object MovieFeatureCacheHandler : FeatureCacheHandler by MediaFeatureCacheHandler("movie", "影视播放")
