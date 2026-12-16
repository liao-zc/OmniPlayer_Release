package com.omniplayer.live.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvMediaProbeTest {
    @Test
    fun parsesMasterPlaylistAndResolvesVariantWithAudioCodecs() {
        val plan = IptvMediaProbe.parseHlsPlaylist(
            """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=1800000,CODECS="avc1.64001f,mp4a.40.2"
                variants/main.m3u8
            """.trimIndent(),
            "https://tv.example/live/index.m3u8"
        )

        assertEquals("https://tv.example/live/variants/main.m3u8", plan?.nextPlaylistUrl)
        assertEquals(true, plan?.audioAvailable)
        assertEquals(true, plan?.videoAvailable)
    }

    @Test
    fun retainsAllHlsVariantsSoBrokenFirstVariantCanFallBack() {
        val plan = IptvMediaProbe.parseHlsPlaylist(
            """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=1800000,CODECS="avc1.64001f,mp4a.40.2"
                high/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=600000,CODECS="avc1.4d401e,mp4a.40.2"
                low/index.m3u8
            """.trimIndent(),
            "https://tv.example/live/master.m3u8"
        )

        assertEquals(2, plan?.variants?.size)
        assertEquals("https://tv.example/live/high/index.m3u8", plan?.variants?.get(0)?.playlistUrl)
        assertEquals("https://tv.example/live/low/index.m3u8", plan?.variants?.get(1)?.playlistUrl)
    }

    @Test
    fun parsesMediaSegmentMapByteRangeAndEncryption() {
        val plan = IptvMediaProbe.parseHlsPlaylist(
            """
                #EXTM3U
                #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
                #EXT-X-MAP:URI="init.mp4"
                #EXT-X-BYTERANGE:100@50
                segment.mp4
            """.trimIndent(),
            "https://tv.example/live/playlist.m3u8"
        )

        assertEquals("https://tv.example/live/segment.mp4", plan?.segmentUrl)
        assertEquals("bytes=50-149", plan?.segmentRange)
        assertEquals("https://tv.example/live/init.mp4", plan?.initializationUrl)
        assertTrue(plan?.encrypted == true)
    }

    @Test
    fun rejectsHttpErrorPagesThatHaveSuccessfulHttpStatus() {
        assertNull(IptvMediaProbe.inspectMedia("<html>expired token</html>".toByteArray(), "text/html"))
        assertNull(IptvMediaProbe.inspectMedia("{\"error\":\"not found\"}".toByteArray(), "application/json"))
        assertTrue(IptvMediaProbe.looksLikeErrorDocument("{ \"message\" : \"upstream unavailable\" }".toByteArray()))
    }

    @Test
    fun recognizesAdditionalMediaContainersWithoutRequiringTrackParsing() {
        assertTrue(IptvMediaProbe.isPlausibleMedia(byteArrayOf(0x46, 0x4C, 0x56, 1)))
        assertTrue(IptvMediaProbe.isPlausibleMedia(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())))
        assertTrue(IptvMediaProbe.isPlausibleMedia(byteArrayOf(0x4F, 0x67, 0x67, 0x53)))
        assertTrue(IptvMediaProbe.isPlausibleMedia(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64)))
        assertTrue(IptvMediaProbe.isPlausibleMedia(byteArrayOf(0x49, 0x44, 0x33, 4)))
    }

    @Test
    fun recognizesUtf8BomBeforeHlsHeader() {
        assertTrue(IptvMediaProbe.isPlausibleHlsPlaylist("\uFEFF#EXTM3U\n#EXTINF:4,\npart.ts".toByteArray()))
    }

    @Test
    fun recognizesDashManifestDespiteXmlDeclaration() {
        val manifest = """<?xml version="1.0"?><MPD type="dynamic"><Period id="live"/></MPD>""".toByteArray()

        assertTrue(IptvMediaProbe.isPlausibleDashManifest(manifest))
        assertEquals("application/dash+xml", IptvMediaMimeType.fromResponse("https://tv.example/live.mpd", "application/dash+xml", manifest))
    }

    @Test
    fun rejectsTransportStreamContainingOnlyNullPackets() {
        val emptyTransportStream = ByteArray(188) { 0xFF.toByte() }.apply {
            this[0] = 0x47
            this[1] = 0x1F
            this[2] = 0xFF.toByte()
            this[3] = 0x10
        }

        assertNull(IptvMediaProbe.inspectMedia(emptyTransportStream, "video/mp2t"))
        assertFalse(IptvMediaProbe.isPlausibleMedia(emptyTransportStream))
    }

    @Test
    fun acceptsTransportSegmentWhenTrackTablesAreOutsideProbeWindow() {
        val segment = ByteArray(188 * 4) { 0x2A }.apply {
            repeat(4) { index ->
                val offset = index * 188
                this[offset] = 0x47
                this[offset + 1] = 0x01
                this[offset + 2] = (index + 1).toByte()
                this[offset + 3] = 0x10
            }
        }

        assertNull(IptvMediaProbe.inspectMedia(segment, "video/mp2t"))
        assertTrue(IptvMediaProbe.isPlausibleMedia(segment))
    }

    @Test
    fun detectsVideoAndAudioTracksInTransportStreamProgramMap() {
        val inspection = IptvMediaProbe.inspectMedia(transportStream(includeAudio = true), "video/mp2t")

        assertNotNull(inspection)
        assertEquals("video/mp2t", inspection?.mimeType)
        assertTrue(inspection?.hasVideo == true)
        assertTrue(inspection?.hasAudio == true)
    }

    @Test
    fun reportsVideoOnlyTransportStreamSoSourceCanPreferAudioAlternative() {
        val inspection = IptvMediaProbe.inspectMedia(transportStream(includeAudio = false), "video/mp2t")

        assertNotNull(inspection)
        assertTrue(inspection?.hasVideo == true)
        assertFalse(inspection?.hasAudio == true)
        assertEquals(false, inspection?.hasAudio)
    }

    @Test
    fun keepsVideoAvailabilityUnknownForUnrecognizedPmtStreamType() {
        val inspection = IptvMediaProbe.inspectMedia(
            transportStream(includeAudio = false, videoStreamType = 0xD2.toByte()),
            "video/mp2t"
        )

        assertNotNull(inspection)
        assertNull(inspection?.hasVideo)
    }

    private fun transportStream(includeAudio: Boolean, videoStreamType: Byte = 0x1B): ByteArray {
        val pat = byteArrayOf(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0x00, 0x01, 0xE1.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00
        )
        val tracks = if (includeAudio) {
            byteArrayOf(videoStreamType, 0xE1.toByte(), 0x01, 0xF0.toByte(), 0x00, 0x0F, 0xE1.toByte(), 0x02, 0xF0.toByte(), 0x00)
        } else {
            byteArrayOf(videoStreamType, 0xE1.toByte(), 0x01, 0xF0.toByte(), 0x00)
        }
        val sectionLength = 9 + tracks.size + 4
        val pmt = byteArrayOf(
            0x02, 0xB0.toByte(), sectionLength.toByte(), 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0xE1.toByte(), 0x00, 0xF0.toByte(), 0x00
        ) + tracks + byteArrayOf(0x00, 0x00, 0x00, 0x00)
        return packet(0, pat) + packet(0x100, pmt) + ByteArray(188) { 0x47 }
    }

    private fun packet(pid: Int, section: ByteArray): ByteArray {
        val packet = ByteArray(188) { 0xFF.toByte() }
        packet[0] = 0x47
        packet[1] = (0x40 or (pid ushr 8)).toByte()
        packet[2] = pid.toByte()
        packet[3] = 0x10
        packet[4] = 0
        section.copyInto(packet, destinationOffset = 5)
        return packet
    }
}
