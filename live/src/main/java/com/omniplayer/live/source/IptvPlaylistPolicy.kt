package com.omniplayer.live.source

import com.omniplayer.live.model.IptvChannel

/** Pure validation for parsed channels and cached playlist refresh decisions. */
object IptvPlaylistPolicy {
    fun isValidChannel(channel: IptvChannel): Boolean = channel.name.isNotBlank() &&
        (channel.url.startsWith("https://", true) || channel.url.startsWith("http://", true))

    fun needsInitialRefresh(channels: List<IptvChannel>): Boolean = channels.none(::isValidChannel)

}
