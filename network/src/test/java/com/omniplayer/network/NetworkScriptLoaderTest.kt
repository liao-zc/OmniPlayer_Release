package com.omniplayer.network

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkScriptLoaderTest {
    @Test
    fun defaultScriptUsesPrimaryAndKnownMirrorsInOrder() {
        assertEquals(
            listOf(
                NetworkScriptConfig.DEFAULT_URL,
                "https://fastly.jsdelivr.net/gh/88lin/video_vip@main/video_vip.user.js",
                "https://raw.githubusercontent.com/88lin/video_vip/main/video_vip.user.js"
            ),
            NetworkScriptLoader.remoteCandidates(NetworkScriptConfig.DEFAULT_URL)
        )
    }

    @Test
    fun customScriptUrlIsNotReplacedByDefaultMirrors() {
        val customUrl = "https://scripts.example/player.user.js"

        assertEquals(listOf(customUrl), NetworkScriptLoader.remoteCandidates(customUrl))
    }
}
