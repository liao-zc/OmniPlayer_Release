package com.omniplayer.live.source

import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvStreamAlternative
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvPlaylistPolicyTest {
    @Test
    fun requiresRefreshWhenThereIsNoValidCachedChannel() {
        assertTrue(IptvPlaylistPolicy.needsInitialRefresh(emptyList()))
        assertTrue(IptvPlaylistPolicy.needsInitialRefresh(listOf(channel("Invalid", "file:///channel"))))
        assertFalse(IptvPlaylistPolicy.needsInitialRefresh(listOf(channel("Valid", "https://stream.example/live"))))
    }

    @Test
    fun rejectsBlankChannelNamesAndNonHttpUrls() {
        assertFalse(IptvPlaylistPolicy.isValidChannel(channel("", "https://stream.example/live")))
        assertFalse(IptvPlaylistPolicy.isValidChannel(channel("Channel", "file:///channel")))
        assertTrue(IptvPlaylistPolicy.isValidChannel(channel("Channel", "http://stream.example/live")))
    }

    @Test
    fun refreshesLegacyOptimizedCacheUntilEveryLineHasAConnectionTime() {
        val legacy = channel("Channel", "https://stream.example/live")
            .copy(alternateStreams = listOf(IptvStreamAlternative("https://stream.example/backup")))
        val measured = legacy.copy(
            connectionTimeMs = 24L,
            alternateStreams = listOf(IptvStreamAlternative("https://stream.example/backup", connectionTimeMs = 38L))
        )

        assertTrue(IptvPlaylistPolicy.needsInitialRefresh(listOf(legacy), requireConnectionTimes = true))
        assertFalse(IptvPlaylistPolicy.needsInitialRefresh(listOf(legacy), requireConnectionTimes = false))
        assertFalse(IptvPlaylistPolicy.needsInitialRefresh(listOf(measured), requireConnectionTimes = true))
    }

    private fun channel(name: String, url: String) = IptvChannel(
        name = name,
        url = url,
        group = "Test",
        logo = "",
        id = "$name-$url"
    )
}
