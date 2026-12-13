package com.omniplayer.movie

internal object MovieTaskDisplayPolicy {
    fun title(episodeTitle: String, seriesTitle: String): String =
        if (episodeTitle.trim() == "\u6b63\u7247") seriesTitle else "$episodeTitle \u00b7 $seriesTitle"
}
