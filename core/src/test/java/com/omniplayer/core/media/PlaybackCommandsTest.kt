package com.omniplayer.core.media

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class PlaybackCommandsTest {
    @Test fun seekingWhilePlayingRestoresPlayIntent() {
        var playWhenReady = true
        var targetPosition = -1L
        val player = fakePlayer(
            getPlayWhenReady = { playWhenReady },
            onSeek = { target ->
                targetPosition = target
                playWhenReady = false // Simulate a player implementation that pauses during seek.
            },
            onPlay = { playWhenReady = true }
        )

        assertEquals(5_000L, PlaybackCommands.seekTo(player, 5_000L))

        assertEquals(5_000L, targetPosition)
        assertTrue("playback intent is restored after seeking", playWhenReady)
    }

    @Test fun seekingWhilePausedDoesNotStartPlayback() {
        var playWhenReady = false
        var playCalls = 0
        val player = fakePlayer(
            getPlayWhenReady = { playWhenReady },
            onSeek = { playWhenReady = false },
            onPlay = { playCalls++; playWhenReady = true }
        )

        PlaybackCommands.seekTo(player, 5_000L)

        assertEquals("paused playback must not be resumed", 0, playCalls)
        assertFalse(playWhenReady)
    }

    private fun fakePlayer(
        getPlayWhenReady: () -> Boolean,
        onSeek: (Long) -> Unit,
        onPlay: () -> Unit,
    ): Player = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        arrayOf(Player::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getDuration" -> 10_000L
            "getPlayWhenReady" -> getPlayWhenReady()
            "seekTo" -> { onSeek((args?.lastOrNull() as Number).toLong()); null }
            "play" -> { onPlay(); null }
            else -> null
        }
    } as Player
}
