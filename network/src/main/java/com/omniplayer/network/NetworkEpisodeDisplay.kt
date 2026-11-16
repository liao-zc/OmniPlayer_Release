package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode

/** One title format shared by episode pickers, player labels, and playback history. */
internal object NetworkEpisodeDisplay {
    fun title(seriesTitle: String, episode: NetworkEpisode): String {
        val series = seriesTitle.trim()
        val raw = episode.title.trim().replace(Regex("\\s+"), " ")
        val withoutSeries = raw.removePrefix(series).trimStart(' ', '-', '–', '—', ':', '：')
        val number = Regex("(?i)(?:episode|ep)\\s*(\\d{1,4})").find(withoutSeries)?.groupValues?.get(1)
        val normalizedEpisode = when {
            withoutSeries.matches(Regex("\\d{1,4}")) -> "第${withoutSeries}集"
            number != null -> "第${number}集"
            withoutSeries.isBlank() -> raw
            else -> withoutSeries
        }.ifBlank { raw }
        val base = if (series.isBlank() || normalizedEpisode == series) normalizedEpisode else "$series - $normalizedEpisode"
        val vipRequired = episode.vipRequired || NetworkCatalog.isVipRequired(raw)
        return if (vipRequired && !base.endsWith("VIP", ignoreCase = true)) "$base VIP" else base
    }
}
