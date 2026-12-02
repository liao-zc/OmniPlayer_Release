package com.omniplayer.live.source

import com.omniplayer.live.model.IptvChannel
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

    private fun channel(name: String, url: String) = IptvChannel(
        name = name,
        url = url,
        group = "Test",
        logo = "",
        id = "$name-$url"
    )
}
