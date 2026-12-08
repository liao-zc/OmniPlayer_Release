package com.omniplayer.live.source

import java.net.URL
import java.nio.charset.Charset

internal data class IptvHlsProbePlan(
    val nextPlaylistUrl: String? = null,
    val variants: List<IptvHlsVariant> = emptyList(),
    val segmentUrl: String? = null,
    val segmentRange: String? = null,
    val initializationUrl: String? = null,
    val audioAvailable: Boolean? = null,
    val videoAvailable: Boolean? = null,
    val encrypted: Boolean = false
)

internal data class IptvHlsVariant(
    val playlistUrl: String,
    val audioAvailable: Boolean?,
    val videoAvailable: Boolean?
)

internal data class IptvMediaInspection(
    val mimeType: String,
    val hasVideo: Boolean? = null,
    val hasAudio: Boolean? = null
)

/** Small bounded inspections used during refresh; full decoding remains the player's job. */
internal object IptvMediaProbe {
    private val audioCodec = Regex("(?i)(?:mp4a|aac|ac-3|ec-3|eac3|ac-4|opus|vorbis|mp3|mp2|dts)")
    private val videoCodec = Regex("(?i)(?:avc[13]|h264|hev1|hvc1|hevc|vp09|vp9|av01|dvh1|dvhe|mp4v|theora|avs3?)")
    private val jsonErrorDocument = Regex("^\\{\\s*\"(?:error|message)\"\\s*:")
    private val dashManifestRoot = Regex("(?is)^(?:<\\?xml[^>]*>\\s*)?<MPD(?:\\s|>)")
    private val dashPeriod = Regex("(?is)<Period(?:\\s|>)")

    fun isPlausibleHlsPlaylist(bytes: ByteArray): Boolean {
        val lines = bytes.toString(Charsets.UTF_8).lineSequence()
            .map { it.trim().trimStart('\uFEFF') }
            .filter(String::isNotEmpty)
        if (lines.firstOrNull()?.startsWith("#EXTM3U", ignoreCase = true) != true) return false
        return lines.drop(1).any { line ->
            line.startsWith("#EXTINF:", true) ||
                line.startsWith("#EXT-X-STREAM-INF:", true) ||
                line.startsWith("#EXT-X-PART:", true) ||
                line.startsWith("#EXT-X-PRELOAD-HINT:", true)
        }
    }

    fun isPlausibleDashManifest(bytes: ByteArray): Boolean {
        val text = bytes.toString(Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return dashManifestRoot.containsMatchIn(text) && dashPeriod.containsMatchIn(text)
    }

    fun parseHlsPlaylist(text: String, baseUrl: String): IptvHlsProbePlan? {
        val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        if (lines.firstOrNull()?.startsWith("#EXTM3U", ignoreCase = true) != true) return null

        val declaredAudio = when {
            lines.any { it.startsWith("#EXT-X-MEDIA:", true) && it.contains("TYPE=AUDIO", true) } -> true
            else -> null
        }
        val variants = lines.indices
            .filter { lines[it].startsWith("#EXT-X-STREAM-INF:", true) }
            .mapNotNull { variantIndex ->
                val reference = lines.drop(variantIndex + 1).firstOrNull { !it.startsWith('#') }
                    ?: return@mapNotNull null
                val codecs = Regex("(?i)CODECS=\"([^\"]*)\"")
                    .find(lines[variantIndex])?.groupValues?.getOrNull(1)
                IptvHlsVariant(
                    playlistUrl = resolve(baseUrl, reference),
                    audioAvailable = declaredAudio ?: codecs?.let(audioCodec::containsMatchIn),
                    videoAvailable = codecs?.let(videoCodec::containsMatchIn)
                )
            }
        if (variants.isNotEmpty()) {
            val firstVariant = variants.first()
            return IptvHlsProbePlan(
                nextPlaylistUrl = firstVariant.playlistUrl,
                variants = variants,
                audioAvailable = firstVariant.audioAvailable,
                videoAvailable = firstVariant.videoAvailable
            )
        }

        var segmentRange: String? = null
        var initializationUrl: String? = null
        var encrypted = false
        var segmentUrl: String? = null
        for (line in lines) {
            when {
                line.startsWith("#EXT-X-KEY:", true) -> {
                    encrypted = !line.contains("METHOD=NONE", true)
                }
                line.startsWith("#EXT-X-MAP:", true) -> {
                    val reference = Regex("(?i)URI=\"([^\"]+)\"")
                        .find(line)?.groupValues?.getOrNull(1)
                    if (reference != null) initializationUrl = resolve(baseUrl, reference)
                }
                line.startsWith("#EXT-X-BYTERANGE:", true) -> {
                    segmentRange = parseByteRange(line.substringAfter(':'))
                }
                !line.startsWith('#') -> {
                    segmentUrl = resolve(baseUrl, line)
                    break
                }
            }
        }
        return segmentUrl?.let {
            IptvHlsProbePlan(
                segmentUrl = it,
                segmentRange = segmentRange,
                initializationUrl = initializationUrl,
                audioAvailable = declaredAudio,
                encrypted = encrypted
            )
        }
    }

    fun inspectMedia(bytes: ByteArray, contentType: String = ""): IptvMediaInspection? {
        if (bytes.isEmpty() || looksLikeErrorDocument(bytes)) return null
        inspectTransportStream(bytes)?.let { return it }
        inspectMp4(bytes)?.let { return it }

        val normalizedType = contentType.substringBefore(';').trim().lowercase()
        if (normalizedType in setOf("video/mp4", "application/mp4") && hasMp4Box(bytes)) {
            return IptvMediaInspection("video/mp4")
        }
        return null
    }

    /** Accept valid media whose track table is outside the bounded probe window. */
    fun isPlausibleMedia(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || looksLikeErrorDocument(bytes)) return false
        return isTransportStream(bytes) || isMp4Container(bytes) || hasAdtsFrame(bytes) ||
            hasPrefix(bytes, 0x46, 0x4C, 0x56) || // FLV
            hasPrefix(bytes, 0x1A, 0x45, 0xDF, 0xA3) || // Matroska/WebM
            hasPrefix(bytes, 0x4F, 0x67, 0x67, 0x53) || // Ogg
            hasPrefix(bytes, 0x52, 0x49, 0x46, 0x46) || // WAV/AVI
            hasPrefix(bytes, 0x00, 0x00, 0x01, 0xBA) || // MPEG program stream
            hasPrefix(bytes, 0x00, 0x00, 0x01, 0xB3) ||
            hasPrefix(bytes, 0x49, 0x44, 0x33) || // ID3-tagged MP3
            hasPrefix(bytes, 0x23, 0x21, 0x41, 0x4D, 0x52) || // AMR
            hasMp3Frame(bytes) || hasPrefix(bytes, 0x0B, 0x77) // MP3/AC-3
    }

    fun isTransportStream(bytes: ByteArray): Boolean = hasValidTransportPackets(bytes)

    fun isMp4Container(bytes: ByteArray): Boolean = hasMp4Box(bytes)

    private fun hasPrefix(bytes: ByteArray, vararg expected: Int): Boolean =
        bytes.size >= expected.size && expected.indices.all { (bytes[it].toInt() and 0xFF) == expected[it] }

    private fun hasMp3Frame(bytes: ByteArray): Boolean {
        if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF) return false
        val second = bytes[1].toInt() and 0xFF
        val third = bytes[2].toInt() and 0xFF
        return second and 0xE0 == 0xE0 &&
            second and 0x18 != 0x08 &&
            second and 0x06 != 0 &&
            third and 0xF0 != 0 && third and 0xF0 != 0xF0 &&
            third and 0x0C != 0x0C
    }

    private fun parseByteRange(value: String): String? {
        val match = Regex("(\\d+)(?:@(\\d+))?").find(value.trim()) ?: return null
        val length = match.groupValues[1].toLongOrNull() ?: return null
        val start = match.groupValues[2].takeIf(String::isNotEmpty)?.toLongOrNull() ?: 0L
        if (length <= 0L) return null
        return "bytes=$start-${start + length - 1}"
    }

    private fun resolve(baseUrl: String, reference: String): String = URL(URL(baseUrl), reference).toString()

    fun looksLikeErrorDocument(bytes: ByteArray): Boolean {
        val prefix = bytes.take(512).toByteArray().toString(Charset.forName("UTF-8"))
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n').lowercase()
        return prefix.startsWith("<!doctype html") || prefix.startsWith("<html") ||
            jsonErrorDocument.containsMatchIn(prefix) ||
            prefix.startsWith("<?xml")
    }

    private fun hasValidTransportPackets(bytes: ByteArray): Boolean {
        val offset = (0 until minOf(188, bytes.size)).firstOrNull { start ->
            bytes[start] == 0x47.toByte() &&
                start + 3 * 188 < bytes.size &&
                bytes[start + 188] == 0x47.toByte() &&
                bytes[start + 376] == 0x47.toByte()
        } ?: return false
        var mediaPackets = 0
        for (packetOffset in offset until bytes.size - 187 step 188) {
            val packet = bytes.copyOfRange(packetOffset, packetOffset + 188)
            if (!isTransportPacket(packet)) continue
            val pid = ((packet[1].toInt() and 0x1f) shl 8) or (packet[2].toInt() and 0xff)
            val adaptationControl = (packet[3].toInt() ushr 4) and 0x03
            if (pid != 0x1fff && adaptationControl in 1..3 && packet.any { it != 0xff.toByte() }) {
                mediaPackets++
            }
        }
        return mediaPackets >= 3
    }

    private fun isTransportPacket(packet: ByteArray): Boolean =
        packet.size == 188 && packet[0] == 0x47.toByte() &&
            ((packet[3].toInt() ushr 4) and 0x03) != 0

    private fun hasAdtsFrame(bytes: ByteArray): Boolean {
        for (offset in 0 until bytes.size - 7) {
            if (bytes[offset] == 0xff.toByte() &&
                (bytes[offset + 1].toInt() and 0xf6) == 0xf0) {
                val frameLength = ((bytes[offset + 3].toInt() and 0x03) shl 11) or
                    ((bytes[offset + 4].toInt() and 0xff) shl 3) or
                    ((bytes[offset + 5].toInt() and 0xe0) ushr 5)
                if (frameLength >= 7 && offset + frameLength <= bytes.size) return true
            }
        }
        return false
    }

    private fun inspectTransportStream(bytes: ByteArray): IptvMediaInspection? {
        val offset = (0 until minOf(188, bytes.size)).firstOrNull { start ->
            bytes[start] == 0x47.toByte() &&
                (start + 188 >= bytes.size || bytes[start + 188] == 0x47.toByte()) &&
                (start + 376 >= bytes.size || bytes[start + 376] == 0x47.toByte())
        } ?: return null
        if (bytes.size - offset < 188) return null

        val packets = (offset until bytes.size - 187 step 188)
            .map { bytes.copyOfRange(it, it + 188) }
            .filter(::isTransportPacket)
        if (packets.size < 2) return null
        val pat = packets.firstNotNullOfOrNull { psiSection(it, 0) } ?: return null
        val pmtPid = parsePmtPid(pat) ?: return null
        val pmt = packets.firstNotNullOfOrNull { psiSection(it, pmtPid) }
            ?: return null
        val tracks = parsePmtTracks(pmt)
        return IptvMediaInspection(
            mimeType = "video/mp2t",
            hasVideo = tracks.first,
            hasAudio = tracks.second
        )
    }

    private fun psiSection(packet: ByteArray, expectedPid: Int): ByteArray? {
        if (packet.size != 188 || packet[0] != 0x47.toByte()) return null
        val pid = ((packet[1].toInt() and 0x1f) shl 8) or (packet[2].toInt() and 0xff)
        val payloadUnitStart = packet[1].toInt() and 0x40 != 0
        if (pid != expectedPid || !payloadUnitStart) return null
        val adaptationControl = (packet[3].toInt() ushr 4) and 0x03
        if (adaptationControl == 0 || adaptationControl == 2) return null
        var payloadOffset = 4
        if (adaptationControl == 3) payloadOffset += 1 + (packet[4].toInt() and 0xff)
        if (payloadOffset >= packet.size) return null
        val pointer = packet[payloadOffset].toInt() and 0xff
        val sectionOffset = payloadOffset + 1 + pointer
        if (sectionOffset + 3 > packet.size) return null
        val sectionLength = ((packet[sectionOffset + 1].toInt() and 0x0f) shl 8) or
            (packet[sectionOffset + 2].toInt() and 0xff)
        val end = sectionOffset + 3 + sectionLength
        if (end > packet.size) return null
        return packet.copyOfRange(sectionOffset, end)
    }

    private fun parsePmtPid(section: ByteArray): Int? {
        if (section.firstOrNull()?.toInt()?.and(0xff) != 0x00) return null
        var offset = 8
        val end = section.size - 4
        while (offset + 4 <= end) {
            val programNumber = ((section[offset].toInt() and 0xff) shl 8) or
                (section[offset + 1].toInt() and 0xff)
            val pid = ((section[offset + 2].toInt() and 0x1f) shl 8) or
                (section[offset + 3].toInt() and 0xff)
            if (programNumber > 0) return pid
            offset += 4
        }
        return null
    }

    private fun parsePmtTracks(section: ByteArray): Pair<Boolean?, Boolean?> {
        if (section.firstOrNull()?.toInt()?.and(0xff) != 0x02 || section.size < 16) return null to null
        val programInfoLength = ((section[10].toInt() and 0x0f) shl 8) or
            (section[11].toInt() and 0xff)
        var offset = 12 + programInfoLength
        val end = section.size - 4
        var hasVideo = false
        var hasAudio = false
        var hasUnknownStream = false
        while (offset + 5 <= end) {
            val streamType = section[offset].toInt() and 0xff
            val descriptorsLength = ((section[offset + 3].toInt() and 0x0f) shl 8) or
                (section[offset + 4].toInt() and 0xff)
            val descriptorStart = offset + 5
            val descriptorEnd = minOf(descriptorStart + descriptorsLength, end)
            when (streamType) {
                0x01, 0x02, 0x10, 0x1b, 0x24, 0x42, 0xdb -> hasVideo = true
                0x03, 0x04, 0x0f, 0x11, 0x81, 0x87, 0x8a -> hasAudio = true
                0x06 -> if (hasAudioDescriptor(section, descriptorStart, descriptorEnd)) {
                    hasAudio = true
                } else {
                    hasUnknownStream = true
                }
                else -> hasUnknownStream = true
            }
            offset = descriptorEnd
        }
        val videoAvailable = when {
            hasVideo -> true
            hasUnknownStream -> null
            else -> false
        }
        val audioAvailable = when {
            hasAudio -> true
            hasUnknownStream -> null
            else -> false
        }
        return videoAvailable to audioAvailable
    }

    private fun hasAudioDescriptor(bytes: ByteArray, start: Int, end: Int): Boolean {
        var offset = start
        while (offset + 2 <= end) {
            val tag = bytes[offset].toInt() and 0xff
            val length = bytes[offset + 1].toInt() and 0xff
            val bodyStart = offset + 2
            val bodyEnd = minOf(bodyStart + length, end)
            if (tag in setOf(0x6a, 0x7a, 0x7c, 0x7b)) return true
            if (tag == 0x05 && bodyEnd - bodyStart >= 4) {
                val registration = bytes.copyOfRange(bodyStart, bodyStart + 4)
                    .toString(Charsets.US_ASCII)
                if (registration in setOf("AC-3", "EAC3", "DTS1", "DTS2", "DTS3", "Opus", "AC-4")) return true
            }
            offset = bodyEnd
        }
        return false
    }

    private fun inspectMp4(bytes: ByteArray): IptvMediaInspection? {
        if (!hasMp4Box(bytes)) return null
        val text = bytes.toString(Charsets.ISO_8859_1)
        val hasAudio = if (text.contains("soun")) true else null
        val hasVideo = if (text.contains("vide")) true else null
        return IptvMediaInspection("video/mp4", hasVideo, hasAudio)
    }

    private fun hasMp4Box(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val type = bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII)
        return type in setOf("ftyp", "styp", "moov", "moof", "mdat", "free", "sidx")
    }
}
