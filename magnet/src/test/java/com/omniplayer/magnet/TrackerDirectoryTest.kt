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
        assertTrue(TrackerDirectory.ENDPOINTS.any { it.endsWith("trackers_best_ip.txt") })
    }

    @Test fun reusesLastSuccessfulMirrorBeforeTryingOtherTrackerSources() {
        val successful = TrackerDirectory.ENDPOINTS[2]

        assertEquals(successful, TrackerDirectory.orderedEndpoints(successful).first())
        assertEquals(TrackerDirectory.ENDPOINTS.toSet(), TrackerDirectory.orderedEndpoints(successful).toSet())
        assertEquals(TrackerDirectory.ENDPOINTS, TrackerDirectory.orderedEndpoints("https://unknown.example/list.txt"))
    }
}
