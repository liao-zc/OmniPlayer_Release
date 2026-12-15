package com.omniplayer.live.source

import com.omniplayer.live.model.IptvChannel
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream

data class IptvProgramme(val title: String, val startsAt: Long, val endsAt: Long)
data class IptvProgrammeInfo(val programmes: List<IptvProgramme>)

/** Reads standard XMLTV programme guides without retaining the full guide in memory. */
object IptvProgramGuideRepository {
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_GUIDE_BYTES = 128L * 1024 * 1024

    fun load(url: String, channels: List<IptvChannel>): Map<String, IptvProgrammeInfo> {
        if (url.isBlank() || channels.isEmpty()) return emptyMap()
        val idToAppChannel = channels.flatMap { channel ->
            listOf(channel.legacyId, channel.name)
                .filter(String::isNotBlank)
                .map { normalize(it) to channel.id }
        }.groupBy({ it.first }, { it.second })
        val wantedIds = idToAppChannel.keys
        if (wantedIds.isEmpty()) return emptyMap()

        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.setRequestProperty("Accept-Encoding", "gzip")
        try {
            val status = connection.responseCode
            require(status in 200..299) { "节目单返回 HTTP $status" }
            var input: InputStream = connection.inputStream
            if (connection.contentEncoding.orEmpty().contains("gzip", true) || url.substringBefore('?').endsWith(".gz", true)) {
                input = GZIPInputStream(input)
            }
            return input.use { parse(LimitedInputStream(it, MAX_GUIDE_BYTES), idToAppChannel, wantedIds) }
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(
        input: InputStream,
        idToAppChannel: Map<String, List<String>>,
        wantedIds: Set<String>
    ): Map<String, IptvProgrammeInfo> {
        val parser = XmlPullParserFactory.newInstance().newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
            setInput(input, null)
        }
        val guideIdsToAppIds = HashMap<String, String>()
        val results = HashMap<String, MutableList<IptvProgramme>>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name.lowercase(Locale.ROOT)) {
                    "channel" -> {
                        val guideId = parser.getAttributeValue(null, "id").orEmpty()
                        val displayNames = mutableListOf<String>()
                        var nested = parser.next()
                        while (!(nested == XmlPullParser.END_TAG && parser.name.equals("channel", true))) {
                            if (nested == XmlPullParser.START_TAG && parser.name.equals("display-name", true)) {
                                parser.nextText().takeIf(String::isNotBlank)?.let(displayNames::add)
                            }
                            nested = parser.next()
                        }
                        val matched = wantedIds.firstOrNull { normalize(it) == normalize(guideId) }
                            ?: displayNames.firstNotNullOfOrNull { name -> idToAppChannel[normalize(name)]?.firstOrNull() }
                        if (guideId.isNotBlank() && matched != null) guideIdsToAppIds[normalize(guideId)] = matched
                    }
                    "programme" -> {
                        val guideChannel = normalize(parser.getAttributeValue(null, "channel").orEmpty())
                        val appChannel = guideIdsToAppIds[guideChannel]
                        val start = parseXmltvDate(parser.getAttributeValue(null, "start").orEmpty())
                        val stop = parseXmltvDate(parser.getAttributeValue(null, "stop").orEmpty())
                        var title = ""
                        var nested = parser.next()
                        while (!(nested == XmlPullParser.END_TAG && parser.name.equals("programme", true))) {
                            if (nested == XmlPullParser.START_TAG && parser.name.equals("title", true) && title.isBlank()) {
                                title = parser.nextText().trim()
                            }
                            nested = parser.next()
                        }
                        if (appChannel != null && title.isNotBlank() && start != null && stop != null && stop > start) {
                            results.getOrPut(appChannel) { mutableListOf() }.add(IptvProgramme(title, start, stop))
                        }
                    }
                }
            }
            event = parser.next()
        }
        return results.mapValues { (_, value) -> IptvProgrammeInfo(value.sortedBy(IptvProgramme::startsAt)) }
    }

    private fun parseXmltvDate(value: String): Long? {
        val formats = listOf("yyyyMMddHHmmss Z", "yyyyMMddHHmmss")
        return formats.firstNotNullOfOrNull { pattern ->
            runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                    .parse(value.trim())?.time
            }.getOrNull()
        }
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)
        .filter(Char::isLetterOrDigit)

    private class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var consumed = 0L
        override fun read(): Int {
            val value = super.read()
            if (value >= 0 && ++consumed > limit) throw java.io.IOException("节目单超过 128 MB 限制")
            return value
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0 && (consumed + count).also { consumed = it } > limit) {
                throw java.io.IOException("节目单超过 128 MB 限制")
            }
            return count
        }
    }

    private const val USER_AGENT = "OmniPlayer/Android"
}

fun formatProgrammeTime(timestamp: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
