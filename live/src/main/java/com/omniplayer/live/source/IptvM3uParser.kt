package com.omniplayer.live.source

import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvChannelIdentity

/** Parses M3U text into a normalized channel catalog. */
internal object IptvM3uParser {
    private const val MAX_CHANNELS = 50_000

    fun parse(text: String, includeDisabledAlternatives: Boolean = true): List<IptvChannel> {
        val channels = mutableListOf<IptvChannel>()
        var title = ""
        var group = "\u5176\u4ed6"
        var logo = ""
        var id = ""
        text.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { rawLine ->
            if (!includeDisabledAlternatives && (
                    rawLine.startsWith("#DISABLED-", true) ||
                        rawLine.startsWith("#http://", true) ||
                        rawLine.startsWith("#https://", true) ||
                        rawLine.startsWith("# http://", true) ||
                        rawLine.startsWith("# https://", true)
                    )
            ) return@forEach
            // Keep disabled alternatives in the candidate set: refresh will test all URLs,
            // then publish only the fastest working source for each channel name.
            val line = when {
                rawLine.startsWith("#DISABLED-EXTINF", true) -> "#" + rawLine.drop("#DISABLED-".length)
                rawLine.startsWith("#DISABLED-URL:", true) -> rawLine.substringAfter(':')
                rawLine.startsWith("#EXTINF", true) -> rawLine
                rawLine.startsWith("#http://", true) || rawLine.startsWith("#https://", true) -> rawLine.drop(1)
                else -> rawLine.removePrefix("# ")
            }
            if (line.startsWith("#EXTINF", true)) {
                title = line.substringAfter(',', "").trim().ifBlank { "\u672a\u547d\u540d\u9891\u9053" }
                group = attribute(line, "group-title").ifBlank { "\u5176\u4ed6" }
                logo = attribute(line, "tvg-logo")
                id = attribute(line, "tvg-id")
            } else if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                require(channels.size < MAX_CHANNELS) { "\u76f4\u64ad\u6e90\u9891\u9053\u8d85\u8fc7 $MAX_CHANNELS \u4e2a\uff0c\u5df2\u505c\u6b62\u89e3\u6790\u4ee5\u907f\u514d\u8bbe\u5907\u5185\u5b58\u8017\u5c3d" }
                val name = title.ifBlank { line.substringAfterLast('/').substringBefore('?').ifBlank { "\u672a\u547d\u540d\u9891\u9053" } }
                channels.add(IptvChannel(name, line, group, logo, IptvChannelIdentity.stableId(id, name, line), id))
                title = ""; group = "\u5176\u4ed6"; logo = ""; id = ""
            }
        }
        return channels.distinctBy { it.id }
    }

    private fun attribute(line: String, key: String): String {
        val pattern = Regex("(?:^|\\s)${Regex.escape(key)}=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
        return pattern.find(line)?.groupValues?.getOrNull(1).orEmpty()
    }
}
