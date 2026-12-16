package com.omniplayer.live.source

import com.omniplayer.live.model.IptvStreamAlternative

internal object IptvPlaybackFallbackPolicy {
    fun next(
        alternatives: List<IptvStreamAlternative>,
        attemptedUrls: Set<String>
    ): IptvStreamAlternative? = alternatives.firstOrNull { alternative ->
        alternative.url.isNotBlank() && alternative.url !in attemptedUrls
    }
}
