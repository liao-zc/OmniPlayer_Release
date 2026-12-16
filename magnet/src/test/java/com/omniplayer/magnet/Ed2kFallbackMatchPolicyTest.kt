package com.omniplayer.magnet

import com.omniplayer.magnet.protocol.ed2k.Ed2kFallbackMatchPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Ed2kFallbackMatchPolicyTest {
    @Test fun selectsAvailableNameMatchAndRejectsUnrelatedOrUnseededResults() {
        val exact = Ed2kFallbackMatchPolicy.Candidate(
            "[视频]SW-130(中文字幕).avi",
            "ed2k://|file|SW-130.avi|100|0123456789ABCDEF0123456789ABCDEF|/",
            sources = 3,
            completeSources = 1
        )
        val unrelated = exact.copy(name = "SW-131(中文字幕).avi", sources = 100)
        val unavailable = exact.copy(name = "SW-130(中文字幕).avi", sources = 0)

        assertEquals(exact.link, Ed2kFallbackMatchPolicy.bestMatch(
            "[视频]SW-130(中文字幕).avi", listOf(unrelated, unavailable, exact)
        )?.candidate?.link)
    }

    @Test fun rejectsAmbiguousAndWeakQueries() {
        val candidate = Ed2kFallbackMatchPolicy.Candidate(
            "Another Film.mp4", "ed2k://file", sources = 2, completeSources = 1
        )
        assertNull(Ed2kFallbackMatchPolicy.bestMatch("video", listOf(candidate)))
        assertNull(Ed2kFallbackMatchPolicy.bestMatch("Spider-Man", listOf(candidate)))
    }
}
