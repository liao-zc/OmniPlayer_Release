package com.omniplayer.live.source

import com.omniplayer.live.model.IptvStreamAlternative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IptvPlaybackFallbackPolicyTest {
    @Test
    fun advancesInRankedOrderAndNeverRepeatsAnAttemptedUrl() {
        val first = IptvStreamAlternative("https://example.test/first", "video/mp2t")
        val second = IptvStreamAlternative("https://example.test/second.m3u8", "application/x-mpegURL")

        assertEquals(second, IptvPlaybackFallbackPolicy.next(listOf(first, second), setOf(first.url)))
        assertNull(IptvPlaybackFallbackPolicy.next(listOf(first, second), setOf(first.url, second.url)))
    }

    @Test
    fun ignoresBlankFallbackUrls() {
        assertNull(IptvPlaybackFallbackPolicy.next(listOf(IptvStreamAlternative(" ")), emptySet()))
    }
}
