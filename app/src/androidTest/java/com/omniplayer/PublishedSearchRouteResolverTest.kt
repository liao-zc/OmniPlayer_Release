package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.magnet.SearchProvider
import com.omniplayer.magnet.SearchProviderProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PublishedSearchRouteResolverTest {
    private val profile = SearchProviderProfile(
        provider = SearchProvider("fixture", "https://entry.example/"),
        hosts = setOf("entry.example", "next.example"),
        resolvePublishedRoute = true,
        routeHosts = setOf("entry.example", "next.example"),
        intermediateHosts = setOf("next.example"),
        encodedAddressVariable = "routeToken"
    )

    @Test fun followsPublishedLinkThenEncodedDestination() {
        val pages = mapOf(
            "https://entry.example/" to """<a class="jump" href="https://next.example/">address</a>""",
            "https://next.example/" to """<script>var routeToken='c2VhcmNoLmV4YW1wbGU='</script>"""
        )
        val fetched = mutableListOf<String>()
        val result = PublishedSearchRouteResolver.resolve("https://entry.example/", profile) { url ->
            fetched += url
            pages[url]
        }
        assertEquals(listOf("https://entry.example/", "https://next.example/"), fetched)
        assertEquals("https://search.example", result)
    }

    @Test fun rejectsInsecureOrLocalPublishedDestinations() {
        assertNull(PublishedSearchRouteResolver.nextAddress(
            "https://entry.example/",
            """<a class="jump" href="http://127.0.0.1:8000/">address</a>""",
            encodedAddressVariable = "routeToken"
        ))
    }
}
