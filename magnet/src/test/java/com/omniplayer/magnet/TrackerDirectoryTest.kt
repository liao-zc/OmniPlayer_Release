package com.omniplayer.magnet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerDirectoryTest {
    @Test fun parsesDnsAndIpTrackersButRejectsUnsupportedWebTorrentTrackers() {
        val trackers = TrackerDirectory.parse(
            """
            # source comment
            udp://tracker.example:1337/announce
            https://185.225.17.100/announce
            wss://tracker.example:443/announce
            malformed tracker
            udp://tracker.example:1337/announce
            """.trimIndent()
        )

        assertEquals(
            listOf("udp://tracker.example:1337/announce", "https://185.225.17.100/announce"),
            trackers
        )
    }

    @Test fun retainsSupportedEntriesBeyondThePreviousLimit() {
        val entries = (1..128).map { "udp://tracker$it.example:1337/announce" }
        assertEquals(entries, TrackerDirectory.parse(entries.joinToString("\n")))
    }

    @Test fun configuresThreeSeparateSourcesWithBundledSnapshots() {
        val sources = TrackerDirectory.sources
        assertEquals(setOf("trackerslist", "ngosang", "adysec"), sources.map { it.id }.toSet())
        assertEquals(3, sources.map { it.asset }.distinct().size)
        assertTrue(sources.all { it.endpoints.isNotEmpty() })
    }
}
