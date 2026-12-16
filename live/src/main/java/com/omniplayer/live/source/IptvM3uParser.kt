package com.omniplayer.live.source

import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvChannelIdentity
import java.net.URI

/** Parses M3U text into a normalized channel catalog. */
internal object IptvM3uParser {
    private const val MAX_CHANNELS = 50_000

    fun parse(text: String, includeDisabledAlternatives: Boolean = true): List<IptvChannel> {
        val channels = mutableListOf<IptvChannel>()
        var title = ""
        var group = "\u5176\u4ed6"
        var logo = ""
        var id = ""
        var pendingTitleFragment = ""
        text.lineSequence().map { it.trim().removePrefix("\uFEFF") }.filter(String::isNotEmpty).forEach { rawLine ->
            if (!includeDisabledAlternatives && (
                    rawLine.startsWith("#DISABLED-", true) ||
                        rawLine.startsWith("#http://", true) ||
                        rawLine.startsWith("#https://", true) ||
                        rawLine.startsWith("# http://", true) ||
                        rawLine.startsWith("# https://", true)
                    )
            ) return@forEach
            // Keep disabled alternatives in the candidate set so refresh can test every URL
            // and publish all reachable routes for each channel.
            val line = when {
                rawLine.startsWith("#DISABLED-EXTINF", true) -> "#" + rawLine.drop("#DISABLED-".length)
                rawLine.startsWith("#DISABLED-URL:", true) -> rawLine.substringAfter(':')
                rawLine.startsWith("#EXTINF", true) -> rawLine
                rawLine.startsWith("#http://", true) || rawLine.startsWith("#https://", true) -> rawLine.drop(1)
                else -> rawLine.removePrefix("# ")
            }
            if (line.startsWith("#EXTM3U", true)) {
                return@forEach
            } else if (line.startsWith("#EXTINF", true)) {
                title = line.substringAfter(',', "").trim().ifBlank { "\u672a\u547d\u540d\u9891\u9053" }
                group = attribute(line, "group-title").ifBlank { "\u5176\u4ed6" }
                logo = normalizeLogo(attribute(line, "tvg-logo"))
                id = attribute(line, "tvg-id")
            } else if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                addChannel(channels, title, line, group, logo, id)
                title = ""; group = "\u5176\u4ed6"; logo = ""; id = ""
                pendingTitleFragment = ""
            } else if (line.startsWith("#", true) || line.startsWith(";")) {
                return@forEach
            } else {
                val fields = line.split(',', limit = 2)
                if (fields.size == 2) {
                    val name = fields[0].trim()
                    val value = fields[1].trim()
                    if (value.contains("#genre#", ignoreCase = true)) {
                        group = name.ifBlank { "\u5176\u4ed6" }
                        pendingTitleFragment = ""
                        return@forEach
                    }
                    if (name.isNotBlank() && value.isNotBlank()) {
                        val completeName = (pendingTitleFragment + name).trim()
                        value.split(Regex("[#,](?=https?://)", RegexOption.IGNORE_CASE))
                            .map(String::trim)
                            .filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
                            .forEach { url -> addChannel(channels, completeName, url, group, "", "") }
                        pendingTitleFragment = ""
                    }
                } else if (fields.size == 1) {
                    if (pendingTitleFragment.isNotBlank() || hasUnclosedTitleDelimiter(line)) {
                        pendingTitleFragment += line
                    }
                }
            }
        }
        return channels.groupBy { it.id }.values.map { duplicates ->
            val first = duplicates.first()
            first.copy(logo = duplicates.firstNotNullOfOrNull { it.logo.takeIf(String::isNotBlank) }.orEmpty())
        }
    }

    private fun addChannel(
        channels: MutableList<IptvChannel>,
        title: String,
        url: String,
        group: String,
        logo: String,
        id: String
    ) {
        require(channels.size < MAX_CHANNELS) { "\u76f4\u64ad\u6e90\u9891\u9053\u8d85\u8fc7 $MAX_CHANNELS \u4e2a\uff0c\u5df2\u505c\u6b62\u89e3\u6790\u4ee5\u907f\u514d\u8bbe\u5907\u5185\u5b58\u8017\u5c3d" }
        val name = title.ifBlank { url.substringAfterLast('/').substringBefore('?').ifBlank { "\u672a\u547d\u540d\u9891\u9053" } }
        channels.add(IptvChannel(name, url, group, logo, IptvChannelIdentity.stableId(id, name, url), id))
    }

    fun extractEpgUrls(text: String, playlistUrl: String): List<String> {
        val marker = Regex("(?i)(?:url-tvg|x-tvg-url|tvg-url|epg-url)\\s*=\\s*(?:[\\\"']([^\\\"']*)[\\\"']|([^,\\s]+))")
            .find(text.lineSequence().firstOrNull { it.contains("#EXTM3U", true) }.orEmpty())
            ?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
            ?.split(',', '|')
            ?.map(String::trim)
            ?.filter(String::isNotBlank)
            .orEmpty()
        return marker.map { address ->
            runCatching { URI(playlistUrl).resolve(address).toString() }.getOrDefault(address)
        }.distinct()
    }

    fun extractEpgUrl(text: String, playlistUrl: String): String = extractEpgUrls(text, playlistUrl).firstOrNull().orEmpty()

    private fun hasUnclosedTitleDelimiter(value: String): Boolean =
        value.count { it in "([{【（《「『" } > value.count { it in ")] }】）》」』".replace(" ", "") }

    private fun attribute(line: String, key: String): String {
        val pattern = Regex(
            "(?:^|\\s)${Regex.escape(key)}\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s,]+))",
            RegexOption.IGNORE_CASE
        )
        val match = pattern.find(line) ?: return ""
        return (1..3).firstNotNullOfOrNull { match.groups[it]?.value }?.trim().orEmpty()
    }

    private fun normalizeLogo(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        else -> value.replace("&amp;", "&", ignoreCase = true)
    }
}
