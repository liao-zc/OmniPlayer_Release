package com.omniplayer.live.source

/** Keeps generic HTTP labels from forcing Media3 to parse a stream as plain text or a file. */
internal object IptvMediaMimeType {
    private val supportedTypes = setOf(
        "application/x-mpegurl",
        "application/vnd.apple.mpegurl",
        "video/mp2t",
        "video/mp4",
        "application/mp4",
        "video/webm",
        "video/x-flv",
        "audio/aac",
        "audio/aacp",
        "audio/mpeg",
        "audio/mp4",
        "audio/ogg",
        "audio/webm",
        "application/dash+xml"
    )

    fun fromResponse(url: String, contentType: String, bytes: ByteArray): String {
        if (IptvMediaProbe.isPlausibleDashManifest(bytes)) return "application/dash+xml"
        if (IptvMediaProbe.looksLikeErrorDocument(bytes)) return ""
        val textPrefix = bytes.take(64).toByteArray()
            .toString(Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (textPrefix.startsWith("#EXTM3U", ignoreCase = true)) return "application/x-mpegURL"

        IptvMediaProbe.inspectMedia(bytes, contentType)?.mimeType?.let { return normalize(it) }
        if (IptvMediaProbe.isTransportStream(bytes)) return "video/mp2t"
        if (IptvMediaProbe.isMp4Container(bytes)) return "video/mp4"
        if (bytes.size >= 3 && bytes[0] == 0x46.toByte() && bytes[1] == 0x4C.toByte() && bytes[2] == 0x56.toByte()) {
            return "video/x-flv"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xF6) == 0xF0) {
            return "audio/aac"
        }

        extensionType(url)?.let { return it }
        return normalize(contentType)
    }

    fun forPlayback(url: String, declaredType: String): String =
        normalize(declaredType).ifBlank { extensionType(url).orEmpty() }

    private fun extensionType(url: String): String? = when (
        url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
    ) {
        "m3u8" -> "application/x-mpegURL"
        "ts", "m2ts", "mts" -> "video/mp2t"
        "mp4", "m4v", "m4s" -> "video/mp4"
        "webm", "mkv" -> "video/webm"
        "flv" -> "video/x-flv"
        "aac" -> "audio/aac"
        "mp3" -> "audio/mpeg"
        "mpd" -> "application/dash+xml"
        "ogg", "opus" -> "audio/ogg"
        else -> null
    }

    private fun normalize(value: String): String {
        val type = value.substringBefore(';').trim().lowercase()
        if (type !in supportedTypes) return ""
        return when (type) {
            "application/vnd.apple.mpegurl", "application/x-mpegurl" -> "application/x-mpegURL"
            "application/mp4" -> "video/mp4"
            else -> type
        }
    }
}
