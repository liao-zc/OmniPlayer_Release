package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CiliduoPublisherTest {
    @Test fun followsTwoPublishedAddressesWithoutFixingEitherDomain() {
        val pages = mapOf(
            "https://ciliduo.org/" to
                """<a class="jump" href="https://next.ciliduo.example/">最新地址</a><script>var spans='aWdub3JlLmV4YW1wbGU='</script>""",
            "https://next.ciliduo.example/" to
                """<script>setTimeout(function(){var spans='c2VhcmNoLmV4YW1wbGU=';location.href="https://"+atob(spans)},200)</script>"""
        )
        val fetched = mutableListOf<String>()
        val result = CiliduoPublisher.resolvePublishedAddress("https://ciliduo.org/") { url ->
            fetched += url
            pages[url]
        }
        assertEquals(listOf("https://ciliduo.org/", "https://next.ciliduo.example/"), fetched)
        assertEquals("https://search.example", result)
    }

    @Test fun rejectsAnUnsafePublishedAddress() {
        assertNull(
            CiliduoPublisher.nextAddress(
                "https://ciliduo.org/",
                """<a class="jump" href="http://127.0.0.1:8000/">最新地址</a>"""
            )
        )
    }
}
