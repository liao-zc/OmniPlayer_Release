package com.omniplayer.network

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkCatalogTest {
    private val site = NetworkSite("fixture", "Fixture", "https://video.example/", "https://video.example/search?q={query}")

    @Test fun extractsNativeVideoCardsWithTitlePosterAndCanonicalLink() {
        val page = Jsoup.parse(
            """
            <article class="video-card"><a href="/watch/42"><img src="/covers/42.jpg" alt="Public Film"><h2>Public Film</h2></a><p>Public description</p></article>
            <script type="application/ld+json">{"@type":"VideoObject","name":"Structured Film","url":"https://video.example/watch/43","contentUrl":"https://cdn.example/43.mp4","thumbnailUrl":"https://video.example/43.jpg"}</script>
            """.trimIndent(), "https://video.example/search?q=film"
        )
        val result = NetworkCatalog.parse(site, "https://video.example/search?q=film", page)
        assertEquals(2, result.size)
        val publicFilm = result.first { it.title == "Public Film" }
        assertEquals("https://video.example/covers/42.jpg", publicFilm.poster)
        assertTrue(result.any { it.title == "Structured Film" })
        assertEquals("https://cdn.example/43.mp4", NetworkCatalog.findStructuredMedia(page))
    }

    @Test fun doesNotTreatArbitraryPageScriptsOrAdFramesAsMediaLinks() {
        val page = Jsoup.parse(
            """
            <iframe src="https://ads.example/promo"></iframe>
            <script>var adVideo = "https://ads.example/promo.mp4";</script>
            """.trimIndent(), "https://video.example/watch/1"
        )
        assertEquals("", NetworkCatalog.findStructuredMedia(page))
    }

    @Test fun doesNotExposeLoginMemberOrAppDownloadPromptsAsVideoCards() {
        val page = Jsoup.parse(
            """
            <article class="video-card"><a href="/watch/public"><img src="/p.jpg" alt="Public title"></a></article>
            <article class="video-card"><a href="/login"><img src="/login.jpg" alt="登录后观看"></a></article>
            <article class="video-card"><a href="/vip/locked"><img src="/vip.jpg" alt="会员专享影片"></a></article>
            <a href="/download-app"><img src="/app.jpg" alt="下载客户端"></a>
            """.trimIndent(), "https://video.example/"
        )
        val result = NetworkCatalog.parse(site, "https://video.example/", page)
        assertEquals(1, result.size)
        assertFalse(result.any { it.title.contains("登录") || it.title.contains("会员") || it.title.contains("客户端") })
    }
}
