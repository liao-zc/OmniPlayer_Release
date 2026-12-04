package com.omniplayer.live.source

import org.junit.Assert.assertEquals
import org.junit.Test

class IptvMediaMimeTypeTest {
    @Test
    fun detectsHlsFromBodyWhenServerUsesGenericMimeTypeAndUrlHasNoExtension() {
        val mimeType = IptvMediaMimeType.fromResponse(
            "https://example.test/live?id=1",
            "application/octet-stream",
            "#EXTM3U\n#EXTINF:4,\nsegment".toByteArray()
        )

        assertEquals("application/x-mpegURL", mimeType)
    }

    @Test
    fun detectsTransportStreamWhenServerClaimsPlainText() {
        val bytes = transportStreamPrefix()

        assertEquals("video/mp2t", IptvMediaMimeType.fromResponse("https://example.test/live", "text/plain", bytes))
    }

    @Test
    fun doesNotPassGenericHttpContentTypesToMedia3() {
        assertEquals("", IptvMediaMimeType.fromResponse("https://example.test/live", "application/octet-stream", byteArrayOf(1, 2, 3)))
        assertEquals("", IptvMediaMimeType.fromResponse("https://example.test/live", "text/plain", byteArrayOf(1, 2, 3)))
    }

    @Test
    fun ignoresPreviouslyCachedGenericMimeTypeButUsesKnownUrlExtension() {
        assertEquals("application/x-mpegURL", IptvMediaMimeType.forPlayback("https://example.test/live.m3u8", "text/plain"))
        assertEquals("", IptvMediaMimeType.forPlayback("https://example.test/live", "application/octet-stream"))
    }

    private fun transportStreamPrefix() = ByteArray(188 * 4) { 0x2A }.apply {
        repeat(4) { packet ->
            val offset = packet * 188
            this[offset] = 0x47
            this[offset + 1] = 0x00
            this[offset + 2] = (packet + 1).toByte()
            this[offset + 3] = 0x10
        }
    }
}
