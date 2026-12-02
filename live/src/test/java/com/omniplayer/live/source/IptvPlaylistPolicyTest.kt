package com.omniplayer.live.source

import com.omniplayer.live.model.IptvChannel
import org.junit.Assert.assertEquals
import org.junit.Test

class IptvPlaylistPolicyTest {
    @Test
    fun keepsPreviousSelectionWhenCurrentRefreshStillListsItsUrlButCannotConfirmIt() {
        val previous = channel("CCTV-1", "https://stream.example/cctv1.m3u8")
        val result = IptvPlaylistPolicy.preserveUnconfirmedSelections(
            candidates = listOf(previous, channel("CCTV-1", "https://backup.example/cctv1.m3u8")),
            previous = listOf(previous),
            selected = emptyList()
        )

        assertEquals(listOf(previous), result)
    }

    @Test
    fun replacesPreviousSelectionWhenRefreshConfirmsAnotherSource() {
        val previous = channel("CCTV-1", "https://stream.example/cctv1.m3u8")
        val confirmed = channel("CCTV-1", "https://backup.example/cctv1.m3u8")
        val result = IptvPlaylistPolicy.preserveUnconfirmedSelections(
            candidates = listOf(previous, confirmed),
            previous = listOf(previous),
            selected = listOf(confirmed)
        )

        assertEquals(listOf(confirmed), result)
    }

    @Test
    fun dropsPreviousSelectionWhenSubscriptionRemovesItsUrl() {
        val previous = channel("CCTV-1", "https://removed.example/cctv1.m3u8")
        val remainingCandidate = channel("CCTV-1", "https://backup.example/cctv1.m3u8")
        val result = IptvPlaylistPolicy.preserveUnconfirmedSelections(
            candidates = listOf(remainingCandidate),
            previous = listOf(previous),
            selected = emptyList()
        )

        assertEquals(emptyList<IptvChannel>(), result)
    }

    private fun channel(name: String, url: String) = IptvChannel(
        name = name,
        url = url,
        group = "央视频道",
        logo = "",
        id = "$name-$url"
    )
}
