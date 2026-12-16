package com.omniplayer.magnet

import com.masterwok.simpletorrentandroid.extensions.TorrentWebSeedPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class WebSeedMetadataTest {
    @Test fun acceptsHttpAndHttpsSeedsAndRejectsOtherSchemes() {
        val values = listOf(
            "https://seed.example/video.mp4",
            "http://seed.example/archive/",
            "ftp://seed.example/not-supported"
        )
        assertEquals(values.take(2), TorrentWebSeedPolicy.httpUrls(values))
    }

    @Test fun rejectsBlankAndRelativeSeedUrls() {
        assertEquals(
            emptyList<String>(),
            TorrentWebSeedPolicy.httpUrls(listOf("", "seed.example/video.mp4", "file:///tmp/video.mp4"))
        )
    }
}
