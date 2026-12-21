package com.omniplayer
import com.omniplayer.core.*
import com.omniplayer.magnet.*


import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchEngineStoreTest {
    @Test fun learnsVerifiedHttpsAliasPerProviderAndAppliesItToGenericProfile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val provider = SearchEngineStore.load(context).single { it.homepage == "https://am.cilido.top/" }
        val other = SearchEngineStore.load(context).first { it.homepage != provider.homepage }
        val alias = "https://rotated-learning-fixture.example/search"
        val saved = SearchEngineStore.learnedHosts(context, provider)
        try {
            SearchEngineStore.clearLearnedHosts(context, provider)
            assertTrue(SearchEngineStore.rememberReachableHost(context, provider, alias))
            assertEquals(setOf("rotated-learning-fixture.example"), SearchEngineStore.learnedHosts(context, provider))
            assertTrue(SearchEngineStore.profile(context, provider)!!.matchesHost("rotated-learning-fixture.example"))
            assertTrue(SearchEngineStore.profile(context, provider)!!.matchesRouteHost("rotated-learning-fixture.example"))
            assertFalse(SearchEngineStore.profile(context, other)?.matchesHost("rotated-learning-fixture.example") == true)
            assertFalse(SearchEngineStore.rememberReachableHost(context, provider, "http://insecure.example/"))
            assertFalse(SearchEngineStore.rememberReachableHost(context, provider, "https://localhost/"))
        } finally {
            SearchEngineStore.clearLearnedHosts(context, provider)
            saved.forEach { SearchEngineStore.rememberReachableHost(context, provider, "https://$it/") }
        }
    }

    @Test fun persistsAvailabilityAndHidesDisabledEnginesFromPicker() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = MagnetSettingsStore.prefs(context)
        val original = SearchEngineStore.load(context)
        val originalDefault = prefs.getString("search-name", SearchEngineStore.defaultName(context)) ?: SearchEngineStore.defaultName(context)
        try {
            val unavailable = original.first()
            val usable = original.last()
            val updated = original.map { engine ->
                when (engine) {
                    unavailable -> engine.copy(enabled = false, available = false, checkMessage = "HTTP 404")
                    usable -> engine.copy(enabled = true, available = true, checkMessage = "search page reachable")
                    else -> engine
                }
            }
            SearchEngineStore.save(context, updated, usable.name)
            val loaded = SearchEngineStore.load(context)
            assertEquals(false, loaded.first { it.homepage == unavailable.homepage }.available)
            assertEquals("HTTP 404", loaded.first { it.homepage == unavailable.homepage }.checkMessage)
            assertEquals(true, loaded.first { it.homepage == usable.homepage }.available)
            org.junit.Assert.assertFalse(SearchEngineStore.selectable(context, loaded).any { it.homepage == unavailable.homepage })
            org.junit.Assert.assertTrue(SearchEngineStore.selectable(context, loaded).any { it.homepage == usable.homepage })
        } finally {
            SearchEngineStore.save(context, original, originalDefault)
        }
    }

    @Test fun removesLegacyMjfEngineAndMigratesSelectedDefault() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = MagnetSettingsStore.prefs(context)
        val original = SearchEngineStore.load(context)
        val originalDefault = prefs.getString("search-name", SearchEngineStore.defaultName(context)) ?: SearchEngineStore.defaultName(context)
        try {
            val legacy = original + SearchProvider("Legacy MJF", "https://www.mjf2020.com/", "https://www.mjf2020.com/ss/?s=%s")
            SearchEngineStore.save(context, legacy, "Legacy MJF")
            val upgraded = SearchEngineStore.load(context)
            org.junit.Assert.assertTrue(upgraded.none { it.homepage.contains("mjf2020.com", true) })
            assertEquals(SearchEngineStore.defaultName(context), prefs.getString("search-name", null))
            assertEquals(upgraded.firstOrNull { it.name == SearchEngineStore.defaultName(context) }?.homepage, prefs.getString("search-url", null))
        } finally {
            SearchEngineStore.save(context, original, originalDefault)
        }
    }

    @Test fun migratesLegacyClg63EngineAndSelectedDefaultToClgIm() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = MagnetSettingsStore.prefs(context)
        val original = SearchEngineStore.load(context)
        val originalDefault = prefs.getString("search-name", SearchEngineStore.defaultName(context)) ?: SearchEngineStore.defaultName(context)
        try {
            val legacy = original.mapNotNull { it.takeUnless { engine -> engine.homepage == "https://clg.im/" } } +
                SearchProvider("clg63.top", "https://clg63.top/")
            SearchEngineStore.save(context, legacy, "clg63.top")
            val upgraded = SearchEngineStore.load(context)
            val migrated = upgraded.single { it.homepage == "https://clg.im/" }
            assertEquals("https://clg.im/", migrated.homepage)
            assertEquals(migrated.name, prefs.getString("search-name", null))
            assertEquals("https://clg.im/", prefs.getString("search-url", null))
            org.junit.Assert.assertTrue(upgraded.none { it.homepage.contains("clg63.top", true) })
        } finally {
            SearchEngineStore.save(context, original, originalDefault)
        }
    }

    @Test fun migratesLegacyDobtEngineAndSelectedDefaultToCiliduo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = MagnetSettingsStore.prefs(context)
        val original = SearchEngineStore.load(context)
        val originalDefault = prefs.getString("search-name", SearchEngineStore.defaultName(context)) ?: SearchEngineStore.defaultName(context)
        try {
            val legacy = original.filterNot { it.homepage == "https://am.cilido.top/" } + SearchProvider("BT搜索（dobt）", "https://mg.dobt.cc/")
            SearchEngineStore.save(context, legacy, "BT搜索（dobt）")
            val upgraded = SearchEngineStore.load(context)
            val migrated = upgraded.single { it.homepage == "https://am.cilido.top/" }
            assertEquals("https://am.cilido.top/", migrated.homepage)
            assertEquals(migrated.name, prefs.getString("search-name", null))
            assertEquals("https://am.cilido.top/", prefs.getString("search-url", null))
            org.junit.Assert.assertTrue(upgraded.none { it.homepage.contains("mg.dobt.cc", true) })
        } finally {
            SearchEngineStore.save(context, original, originalDefault)
        }
    }

    @Test fun keepsEnginesAndSupportsEditDeleteAndTwentyEngineLimit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = MagnetSettingsStore.prefs(context)
        val original = SearchEngineStore.load(context)
        val originalDefault = prefs.getString("search-name", SearchEngineStore.defaultName(context)) ?: SearchEngineStore.defaultName(context)
        try {
            org.junit.Assert.assertTrue(original.size >= 5)
            org.junit.Assert.assertTrue(original.map { it.homepage }.any { it.contains("clg.im", true) })
            org.junit.Assert.assertTrue(original.map { it.homepage }.any { it.contains("am.cilido.top", true) })
            org.junit.Assert.assertTrue(original.none { it.homepage.contains("mg.dobt.cc", true) })
            org.junit.Assert.assertTrue(original.none { it.homepage.contains("clg63.top", true) })
            org.junit.Assert.assertTrue(original.none { it.homepage.contains("mjf2020.com", true) })
            listOf("https://0mag.biz/", "https://cilibao.top/", "https://btfox.xyz/").forEach { homepage ->
                org.junit.Assert.assertTrue("Missing bundled provider $homepage", original.any { it.homepage == homepage })
            }
            assertEquals("磁力狗", SearchEngineStore.defaultName(context))
            val clg = original.single { it.homepage == "https://clg.im/" }
            val edited = original.map { if (it.homepage == clg.homepage) it.copy(name = "clg edited") else it }
            val engineToDelete = edited.first { it.name != SearchEngineStore.defaultName(context) && it.name != "clg edited" }
            val withoutOne = edited.filterNot { it.name == engineToDelete.name }
            SearchEngineStore.save(context, withoutOne, "磁力狗")
            assertEquals(original.size - 1, SearchEngineStore.load(context).size)
            org.junit.Assert.assertTrue(SearchEngineStore.load(context).any { it.name == "clg edited" })
            var rejectedTooMany = false
            try {
                SearchEngineStore.save(context, (0..20).map { SearchProvider("E$it", "https://e$it.example/") }, "E0")
            } catch (_: IllegalArgumentException) { rejectedTooMany = true }
            org.junit.Assert.assertTrue(rejectedTooMany)
        } finally {
            SearchEngineStore.save(context, original, originalDefault)
        }
    }

    @Test fun catalogUpgradeAddsNewSourcesOnceAndKeepsUserDeletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = MagnetSettingsStore.prefs(context)
        val original = SearchEngineStore.load(context)
        val originalDefault = prefs.getString("search-name", SearchEngineStore.defaultName(context)) ?: SearchEngineStore.defaultName(context)
        try {
            val oldList = original.filterNot { it.homepage in setOf("https://0mag.biz/", "https://cilibao.top/", "https://btfox.xyz/") }
            SearchEngineStore.save(context, oldList, originalDefault)
            prefs.edit().putInt("search-engine-catalog-revision", 1).apply()
            val upgraded = SearchEngineStore.load(context)
            assertEquals(3, upgraded.count { it.homepage in setOf("https://0mag.biz/", "https://cilibao.top/", "https://btfox.xyz/") })
            val afterDelete = upgraded.filterNot { it.homepage == "https://0mag.biz/" }
            SearchEngineStore.save(context, afterDelete, originalDefault)
            assertEquals(afterDelete, SearchEngineStore.load(context))
        } finally {
            SearchEngineStore.save(context, original, originalDefault)
        }
    }
}
