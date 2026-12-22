package com.omniplayer.core.media

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player

/** Common transport behavior used by media features while each feature retains its own media source. */
object PlaybackCommands {
    fun toggle(player: Player): Boolean {
        if (player.isPlaying) player.pause() else player.play()
        return player.isPlaying
    }

    fun seekTo(player: Player, positionMs: Long): Long {
        val duration = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = positionMs.coerceIn(0L, duration)
        val shouldResume = player.playWhenReady
        player.seekTo(target)
        if (shouldResume) player.play()
        return target
    }

    fun seekBy(player: Player, offsetMs: Long): Long =
        seekTo(player, (player.currentPosition.coerceAtLeast(0L) + offsetMs).coerceAtLeast(0L))

    fun setSpeed(player: Player, speed: Float): Float {
        val normalized = speed.coerceIn(0.25f, 4f)
        player.playbackParameters = PlaybackParameters(normalized)
        return normalized
    }
}
