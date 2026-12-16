package com.omniplayer.core.preferences

import com.omniplayer.core.AutoCachePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCachePolicyTest {
    @Test
    fun cacheIsRetainedOnlyAfterFiveMinutesOfEffectivePlayback() {
        assertFalse(AutoCachePolicy.shouldRetain(AutoCachePolicy.RETAIN_AFTER_MS - 1L))
        assertTrue(AutoCachePolicy.shouldRetain(AutoCachePolicy.RETAIN_AFTER_MS))
        assertTrue(AutoCachePolicy.shouldRetain(AutoCachePolicy.RETAIN_AFTER_MS + 1L))
    }
}
