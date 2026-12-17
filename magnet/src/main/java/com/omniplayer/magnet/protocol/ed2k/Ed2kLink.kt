package com.omniplayer.magnet.protocol.ed2k

import java.net.URLDecoder
import java.net.URLEncoder

data class Ed2kLink(
    val name: String,
    val size: Long,
    val hash: String,
    val canonicalUri: String
) {
    companion object {
        private val linkPattern = Regex("(?i)ed2k://\\|file\\|([^|]*)\\|(\\d+)\\|([a-f0-9]{32})\\|((?:[^|]*\\|)*)/")

        fun parse(raw: String): Ed2kLink? = runCatching {
            val decodedEntities = raw.trim().replace("&amp;", "&", ignoreCase = true)
                .replace(Regex("&#(?:x([0-9a-f]+)|(\\d+));", RegexOption.IGNORE_CASE)) { match ->
                    val codePoint = match.groups[1]?.value?.toInt(16) ?: match.groups[2]!!.value.toInt()
                    if (Character.isValidCodePoint(codePoint)) String(Character.toChars(codePoint)) else ""
                }
            val encoded = decodedEntities.replace(Regex("%7c", RegexOption.IGNORE_CASE), "|")
            val match = linkPattern.find(encoded) ?: return null
            val name = decodeName(match.groupValues[1]).substringAfterLast('/').substringAfterLast('\\')
                .trim().takeIf(String::isNotEmpty) ?: return null
            val size = match.groupValues[2].toLongOrNull()?.takeIf { it > 0L } ?: return null
            val hash = match.groupValues[3].lowercase()
            val sourceMetadata = match.groupValues[4]
            val canonicalName = URLEncoder.encode(name, Charsets.UTF_8.name()).replace("+", "%20")
            Ed2kLink(name, size, hash, "ed2k://|file|$canonicalName|$size|$hash|$sourceMetadata/")
        }.getOrNull()

        private fun decodeName(raw: String): String = URLDecoder.decode(
            raw.replace("+", "%2B"), Charsets.UTF_8.name()
        )
    }
}
