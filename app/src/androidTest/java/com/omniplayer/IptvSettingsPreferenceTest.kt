package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.live.IptvStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IptvSettingsPreferenceTest {
    @Test
    fun optimizationDefaultsOnAndStoredChoiceIsPersistent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("iptv-player", 0)
        val key = "optimize-channel-list-on-refresh"
        val hadPreviousValue = preferences.contains(key)
        val previousValue = preferences.getBoolean(key, true)

        try {
            preferences.edit().remove(key).commit()
            assertTrue(IptvStore.optimizeChannelListOnRefresh(context))

            IptvStore.setOptimizeChannelListOnRefresh(context, false)
            assertFalse(context.getSharedPreferences("iptv-player", 0)
                .getBoolean(key, true))
            assertFalse(IptvStore.optimizeChannelListOnRefresh(context))

            IptvStore.setOptimizeChannelListOnRefresh(context, true)
            assertTrue(IptvStore.optimizeChannelListOnRefresh(context))
        } finally {
            preferences.edit().apply {
                if (hadPreviousValue) putBoolean(key, previousValue) else remove(key)
            }.commit()
        }
    }
}
