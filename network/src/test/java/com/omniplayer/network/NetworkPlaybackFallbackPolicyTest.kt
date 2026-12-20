package com.omniplayer.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPlaybackFallbackPolicyTest {
    @Test
    fun playerUsesGenericParserFallbackPolicy() {
        assertTrue(NetworkPlaybackFallbackPolicy.allowsParserFallback())
    }
}
