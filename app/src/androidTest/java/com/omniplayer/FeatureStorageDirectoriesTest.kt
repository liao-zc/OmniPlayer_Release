package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.FeatureCacheRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class FeatureStorageDirectoriesTest {
    @Test
    fun eachPlaybackFeatureRegistersAnIndependentCacheHandler() {
        val handlers = FeatureCacheRegistry.all()

        assertEquals(setOf("magnet", "movie", "network", "live"), handlers.map { it.featureId }.toSet())
        assertEquals(4, handlers.map { it.title }.toSet().size)
    }

    @Test
    fun allFeatureDownloadAndCacheRootsUseTheRequestedAppFolders() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val appFiles = context.getExternalFilesDir(null) ?: context.filesDir
        val preferences = context.getSharedPreferences("feature-download-directories", 0)
        val features = listOf("magnet", "movie", "network", "live")

        features.forEach { feature -> FeatureDownloadDirectories.ensureDefaults(context, feature) }

        features.forEach { feature ->
            val configured = preferences.getString(feature, null)?.takeIf(String::isNotBlank)
            val expectedDownload = configured?.let(::File)?.canonicalFile
                ?: File(File(appFiles, "Downloads"), feature).canonicalFile
            val expectedCache = File(File(appFiles, "Cache"), feature).canonicalFile
            val download = File(FeatureDownloadDirectories.path(context, feature)).canonicalFile
            val cache = FeatureDownloadDirectories.cachePath(context, feature).canonicalFile
            assertEquals(expectedDownload, download)
            assertEquals(expectedCache, cache)
            assertTrue(download.isDirectory)
            assertTrue(cache.isDirectory)
            assertTrue(File(cache, "images").isDirectory)
        }
    }
}
