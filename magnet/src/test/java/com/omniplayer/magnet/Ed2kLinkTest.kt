package com.omniplayer.magnet

import com.omniplayer.magnet.engine.PersistedTaskPolicy
import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class Ed2kLinkTest {
    @Test fun parsesAndCanonicalizesStandardLink() {
        val parsed = Ed2kLink.parse("ed2k://|file|A%20video.mkv|1048576|0123456789abcdef0123456789abcdef|/")
        assertNotNull(parsed)
        assertEquals("A video.mkv", parsed?.name)
        assertEquals(1_048_576L, parsed?.size)
        assertEquals("0123456789abcdef0123456789abcdef", parsed?.hash)
        assertEquals("ed2k://|file|A%20video.mkv|1048576|0123456789abcdef0123456789abcdef|/", parsed?.canonicalUri)
    }

    @Test fun acceptsHtmlEncodedAndWrappedLinks() {
        val parsed = Ed2kLink.parse("<a href=\"ed2k://&#124;file&#124;film.mkv&#124;10&#124;0123456789abcdef0123456789abcdef&#124;/\">download</a>")
        assertEquals("film.mkv", parsed?.name)
        assertEquals("ed2k://|file|film.mkv|10|0123456789abcdef0123456789abcdef|/", parsed?.canonicalUri)
    }

    @Test fun acceptsOptionalSourceHintsAndCreatesStableTaskIdentity() {
        val source = "ed2k://|file|clip.mkv|10|0123456789abcdef0123456789abcdef|sources,192.0.2.2:4662|/"
        val parsed = Ed2kLink.parse(source)
        assertEquals("clip.mkv", parsed?.name)
        assertEquals("0123456789abcdef0123456789abcdef", parsed?.hash)
        assertEquals(parsed?.hash, TorrentTasks.taskIdForSource(source))
        assertEquals(true, PersistedTaskPolicy.validIdentity(parsed!!.hash, parsed.canonicalUri))
    }

    @Test fun rejectsInvalidHashSizeAndLinkKinds() {
        assertNull(Ed2kLink.parse("ed2k://|file|film.mkv|0|0123456789abcdef0123456789abcdef|/"))
        assertNull(Ed2kLink.parse("ed2k://|file|film.mkv|10|not-a-hash|/"))
        assertNull(Ed2kLink.parse("ed2k://|server|example.org|4661|/"))
    }
}
