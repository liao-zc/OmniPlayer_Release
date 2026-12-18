package com.omniplayer

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.movie.MovieSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MovieSourcePresetCatalogTest {
    @Test fun bundledCatalogContainsAllSingleAndMultiSourcePresets() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sources = MovieSources.presets(context)
        val multiSourceIds = setOf("yh", "yh-backup", "xiaosa", "xhztv-dc", "xhztv-backup", "shiguang")

        assertEquals("Every bundled source has a unique ID", sources.size, sources.map { it.id }.distinct().size)
        assertTrue("All supplied single source presets remain bundled", sources.count { it.id !in multiSourceIds } >= 20)
        assertTrue("All supplied multi source presets remain bundled", sources.count { it.id in multiSourceIds } >= 6)
        assertEquals("Exactly one source is marked as the default", 1, sources.count { it.defaultSelected })
    }
}
