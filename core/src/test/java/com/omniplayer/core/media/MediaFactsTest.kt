package com.omniplayer.core.media

import com.omniplayer.core.MediaFacts
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MediaFactsTest {
    @Test fun matroskaDurationCanBeReadFromAValidPartialPrefix() {
        val scale = byteArrayOf(0x2A, 0xD7.toByte(), 0xB1.toByte(), 0x83.toByte(), 0x0F, 0x42, 0x40)
        val duration = byteArrayOf(0x44, 0x89.toByte(), 0x88.toByte()) +
            ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(3723.5).array()
        val infoPayload = scale + duration
        val info = byteArrayOf(0x15, 0x49, 0xA9.toByte(), 0x66, (0x40 or (infoPayload.size shr 8)).toByte(), infoPayload.size.toByte()) + infoPayload
        val segment = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0x01) + ByteArray(7) { 0xFF.toByte() } + info
        val prefix = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x80.toByte()) + segment

        assertEquals(3_723L to 0, MediaFacts.probeMatroskaHeader(prefix))
    }

    @Test fun matroskaDurationProbeReturnsUnknownWhenIndexPrefixHasNoInfoElement() {
        val prefix = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x80.toByte()) +
            byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0x01) + ByteArray(7) { 0xFF.toByte() }

        assertEquals(0L to 0, MediaFacts.probeMatroskaHeader(prefix))
    }
}
