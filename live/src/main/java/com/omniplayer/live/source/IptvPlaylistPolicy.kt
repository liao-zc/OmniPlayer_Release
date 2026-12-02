package com.omniplayer.live.source

import com.omniplayer.live.model.IptvChannel
import java.util.Locale

/** Pure validation for parsed channels and cached playlist refresh decisions. */
object IptvPlaylistPolicy {
    fun isValidChannel(channel: IptvChannel): Boolean = channel.name.isNotBlank() &&
        (channel.url.startsWith("https://", true) || channel.url.startsWith("http://", true))

    fun needsInitialRefresh(channels: List<IptvChannel>): Boolean = channels.none(::isValidChannel)

    /** Keep a last-known channel only when this refresh still lists its selected URL. */
    fun preserveUnconfirmedSelections(
        candidates: List<IptvChannel>,
        previous: List<IptvChannel>,
        selected: List<IptvChannel>
    ): List<IptvChannel> {
        val currentUrlsByName = candidates.groupBy(::channelKey)
            .mapValues { (_, channels) -> channels.mapTo(mutableSetOf()) { it.url.trim() } }
        val selectedNames = selected.mapTo(mutableSetOf(), ::channelKey)
        val retained = previous.filter { channel ->
            val key = channelKey(channel)
            key !in selectedNames && channel.url.trim() in currentUrlsByName[key].orEmpty()
        }
        return (selected + retained).distinctBy(::channelKey)
    }

    private fun channelKey(channel: IptvChannel): String = channel.name.trim().lowercase(Locale.ROOT)
}
