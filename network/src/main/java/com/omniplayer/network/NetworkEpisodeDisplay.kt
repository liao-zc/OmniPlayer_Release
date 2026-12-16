package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode

/** One title format shared by episode pickers, player labels, and playback history. */
internal object NetworkEpisodeDisplay {
    private val plainNumber = Regex("^(?:第\\s*)?(\\d{1,4})\\s*(?:集|期|话)?$")
    private val englishNumber = Regex("(?i)^(?:episode|ep)\\s*0*(\\d{1,4})$")
    private val chineseNumber = Regex("^第?\\s*([零〇一二三四五六七八九十百千两]{1,6})\\s*(?:集|期|话)$")
    private val trailingEpisode = Regex("^(.*?)\\s*(?:第\\s*)?(\\d{1,4}|[零〇一二三四五六七八九十百千两]{1,6})\\s*(?:集|期|话)$")
    private val chineseDigits = mapOf('零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)

    fun normalizeSeriesTitle(
        preferredTitle: String,
        episodes: List<NetworkEpisode>,
        preferSelectedSeries: Boolean = false
    ): String {
        val preferred = preferredTitle.trim()
        val inferred = episodes.mapNotNull { embeddedSeries(it.title) }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            .orEmpty()
        return if (preferSelectedSeries && preferred.isNotBlank()) preferred else chooseSeriesTitle(preferred, inferred)
    }

    private fun chooseSeriesTitle(preferred: String, inferred: String): String = when {
            inferred.isBlank() -> preferred
            preferred.isBlank() || !sameSeries(preferred, inferred) -> inferred
            else -> preferred
    }

    fun title(seriesTitle: String, episode: NetworkEpisode, preferSelectedSeries: Boolean = false): String {
        val raw = episode.title.trim().replace(Regex("\\s+"), " ")
        val vipRequired = episode.vipRequired || NetworkCatalog.isVipRequired(raw)
        val displayRaw = if (vipRequired) raw.replace(Regex("(?i)\\s*(?:VIP|大会员|会员)$"), "").trim() else raw
        val selectedSeries = seriesTitle.trim()
        if (preferSelectedSeries && selectedSeries.isNotBlank()) {
            val datePrefix = Regex("^(\\d{8})(?=\\D)").find(displayRaw)?.groupValues?.get(1).orEmpty()
            val cloudLabel = displayRaw.removePrefix(datePrefix).trim()
            val numberedCloudLabel = Regex("第\\s*([0-9零〇一二三四五六七八九十百千两]{1,6})\\s*(?:集|期|话)(.*)$")
                .find(cloudLabel)
            val cloudNumber = numberedCloudLabel?.groupValues?.get(1)?.let(::parseNumber)
            if (cloudNumber != null) {
                val descriptor = numberedCloudLabel.groupValues[2].trim().trimStart(' ', '·', '-', '–', '—', ':', '：')
                val episodeLabel = buildString {
                    if (datePrefix.isNotBlank()) append("$datePrefix ")
                    append("第${cloudNumber}集")
                    descriptor.takeIf(String::isNotBlank)?.let { append(" · $it") }
                }
                val base = "$selectedSeries - $episodeLabel"
                return if (vipRequired && !base.endsWith("VIP", ignoreCase = true)) "$base VIP" else base
            }
            if (cloudLabel != displayRaw && cloudLabel.isNotBlank()) {
                val retainedLabel = if (datePrefix.isNotBlank()) displayRaw else cloudLabel
                val base = "$selectedSeries - $retainedLabel"
                return if (vipRequired && !base.endsWith("VIP", ignoreCase = true)) "$base VIP" else base
            }
        }
        val series = if (preferSelectedSeries && selectedSeries.isNotBlank()) selectedSeries
            else chooseSeriesTitle(selectedSeries, embeddedSeries(displayRaw).orEmpty())
        val withoutSeries = displayRaw.removePrefix(series).trimStart(' ', '-', '–', '—', ':', '：')
        val directNumber = episodeNumber(withoutSeries)
        val (displaySeries, normalizedEpisode) = if (directNumber != null) {
            series to "第${directNumber}集"
        } else {
            val suffix = trailingEpisode.matchEntire(displayRaw)
            val suffixNumber = suffix?.groupValues?.get(2)?.let(::parseNumber)
            if (suffixNumber != null) {
                val embeddedSeries = suffix.groupValues[1].trim().trimEnd('-', '–', '—', ':', '：')
                (series.ifBlank { embeddedSeries }) to "第${suffixNumber}集"
            } else {
                series to withoutSeries.ifBlank { displayRaw }
            }
        }
        val base = if (displaySeries.isBlank() || normalizedEpisode == displaySeries) {
            normalizedEpisode
        } else {
            "$displaySeries - $normalizedEpisode"
        }
        return if (vipRequired && !base.endsWith("VIP", ignoreCase = true)) "$base VIP" else base
    }

    private fun episodeNumber(label: String): Int? = when {
        plainNumber.matches(label) -> plainNumber.matchEntire(label)?.groupValues?.get(1)?.toIntOrNull()
        englishNumber.matches(label) -> englishNumber.matchEntire(label)?.groupValues?.get(1)?.toIntOrNull()
        chineseNumber.matches(label) -> chineseNumber.matchEntire(label)?.groupValues?.get(1)?.let(::parseChineseNumber)
        else -> null
    }

    private fun parseNumber(value: String): Int? = value.toIntOrNull() ?: parseChineseNumber(value)

    private fun embeddedSeries(title: String): String? {
        val withoutVip = title.trim().replace(Regex("(?i)\\s*(?:VIP|大会员|会员)$"), "")
        val prefix = trailingEpisode.matchEntire(withoutVip)?.groupValues?.get(1)
            ?.trim()?.trimEnd('-', '–', '—', ':', '：')
        return prefix?.takeIf(String::isNotBlank)
    }

    private fun sameSeries(first: String, second: String): Boolean {
        val left = first.trim().trimEnd('-', '–', '—', ':', '：')
        val right = second.trim().trimEnd('-', '–', '—', ':', '：')
        return left.equals(right, ignoreCase = true) || left.startsWith(right, ignoreCase = true) || right.startsWith(left, ignoreCase = true)
    }

    private fun parseChineseNumber(value: String): Int? {
        if (value.all { it in chineseDigits }) return value.fold(0) { total, char -> total * 10 + chineseDigits.getValue(char) }

        val total = 0
        var section = 0
        var number = 0
        for (char in value) {
            val digit = chineseDigits[char]
            if (digit != null) {
                number = digit
                continue
            }
            val unit = when (char) {
                '十' -> 10
                '百' -> 100
                '千' -> 1_000
                else -> return null
            }
            section += (if (number == 0) 1 else number) * unit
            number = 0
        }
        return (total + section + number).takeIf { it in 1..9_999 }
    }
}
