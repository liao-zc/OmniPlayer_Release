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
    @Test fun everyBuiltInSiteHasIndependentDetailEpisodeRules() {
        val fixtures = mapOf(
            "iqiyi" to "<div class='qy-episode'><a href='/play/iqiyi'>iQIYI Episode</a></div><div class='iqp-playbox'><video src='https://cdn.example/iqiyi.mp4'></video></div>",
            "tencent" to "<div class='episode_list'><a href='/play/tencent'>Tencent Episode</a></div><div class='txp_video_container'><video src='https://cdn.example/tencent.m3u8'></video></div>",
            "youku" to "<div class='anthology-content'><a href='/play/youku'>Youku Episode</a></div><div class='yk-player'><video src='https://cdn.example/youku.mp4'></video></div>",
            "mango" to "<div class='episode-box'><a href='/play/mango'>Mango Episode</a></div><div class='mgtv-player'><video src='https://cdn.example/mango.mpd'></video></div>",
            "bilibili" to "<div id='multi_page'><a href='/play/bilibili'>Bilibili Episode</a></div><div class='bpx-player-video-wrap'><video src='https://cdn.example/bilibili.mp4'></video></div>"
        )
        val siteIds = fixtures.keys
        assertEquals(siteIds, NetworkSiteAdapters.builtInSiteIds())
        siteIds.forEach { id ->
            val site = NetworkSite(id, id, "https://video.example/", "https://video.example/search?q={query}")
            val fixture = Jsoup.parse("<html><head><meta property='og:description' content='Public series description'></head><body><h1>Series Detail</h1>${fixtures.getValue(id)}</body></html>", "https://video.example/detail/1")
            val source = NetworkVideo("series", "Series", fixture.baseUri())
            val detail = NetworkCatalog.parseDetail(site, source, fixture)
            assertEquals("$id detail title", "Series Detail", detail.video.title)
            assertEquals("$id description", "Public series description", detail.description)
            assertEquals("$id episode rule", listOf("${idToDisplayName(id)} Episode"), detail.episodes.map { it.title })
            assertEquals("$id episode URL", "https://video.example/play/$id", detail.episodes.single().pageUrl)
            val extension = when (id) { "tencent" -> "m3u8"; "mango" -> "mpd"; else -> "mp4" }
            assertEquals("$id media rule", "https://cdn.example/$id.$extension", NetworkCatalog.extractPublicMedia(site, fixture))
        }
    }

    private fun idToDisplayName(id: String) = when (id) {
        "iqiyi" -> "iQIYI"
        "tencent" -> "Tencent"
        "youku" -> "Youku"
        "mango" -> "Mango"
        else -> "Bilibili"
    }

    @Test fun officialSearchAdaptersKeepSeriesTitlesDetailsAndEpisodeCounts() {
        val youku = org.json.JSONObject("""{"pageComponentList":[{"commonData":{"showId":"show-1","episodeTotal":40,"feature":"40集全","titleDTO":{"displayName":"少年包青天"},"posterDTO":{"vThumbUrl":"https://img.example/poster.jpg"}}}]}""")
        val youkuResult = NetworkSiteSearchAdapters.parseYouku(youku).single()
        assertEquals("少年包青天", youkuResult.title)
        assertEquals("https://v.youku.com/v_show/id_show-1.html", youkuResult.url)
        assertEquals(40, youkuResult.episodeCount)

        val iqiyi = org.json.JSONObject("""{"data":{"docinfos":[{"albumDocInfo":{"albumTitle":"少年包青天Ⅲ","albumId":"1173","albumLink":"http://www.iqiyi.com/a_1.html","albumImg":"http://img.example/i.jpg","itemTotalNumber":45}}]}}""")
        val iqiyiResult = NetworkSiteSearchAdapters.parseIqiyi(iqiyi).single()
        assertEquals("少年包青天Ⅲ", iqiyiResult.title)
        assertEquals("https://www.iqiyi.com/a_1.html", iqiyiResult.url)
        assertEquals(45, iqiyiResult.episodeCount)

        val tencent = org.json.JSONObject("""{"data":{"normalList":{"itemList":[{"videoInfo":{"id":"vid-1","title":"少年包青天","subjectDoc":{"id":"cover-1","videoNum":40}}}]}}}""")
        val tencentResult = NetworkSiteSearchAdapters.parseTencent(tencent).single()
        assertEquals("少年包青天", tencentResult.title)
        assertTrue(tencentResult.url.startsWith("https://v.qq.com/"))
        assertEquals(40, tencentResult.episodeCount)

        val mango = org.json.JSONObject("""{"data":{"contents":[{"type":"video","data":[{"id":"m1","title":"少年包青天","url":"https://www.mgtv.com/b/1.html","videoCount":40}]}]}}""")
        val mangoResult = NetworkSiteSearchAdapters.parseMango(mango).single()
        assertEquals("少年包青天", mangoResult.title)
        assertEquals(40, mangoResult.episodeCount)

        val bili = org.json.JSONObject("""{"data":{"result":[{"result_type":"video","data":[{"bvid":"BV1abc","title":"《<em class=keyword>少年包青天</em>》共40集","arcurl":"http://www.bilibili.com/video/BV1abc","pic":"//i.example/a.jpg"}]}]}}""")
        val biliResult = NetworkSiteSearchAdapters.parseBilibili(bili).single()
        assertEquals("《少年包青天》共40集", biliResult.title)
        assertEquals("https://www.bilibili.com/video/BV1abc", biliResult.url)
        assertEquals(0, biliResult.episodeCount)
    }

    @Test fun customSiteUsesGenericEpisodeRules() {
        val site = NetworkSite("custom-site", "Custom", "https://custom.example/", "https://custom.example/search?q={query}")
        val page = Jsoup.parse(
            "<h1>Public Film</h1><div class=episode-list><a href=\"https://cdn.example/film.m3u8\">Episode</a></div>",
            "https://custom.example/watch/1"
        )
        val detail = NetworkCatalog.parseDetail(site, NetworkVideo("film", "Film", page.baseUri()), page)
        assertEquals("Episode", detail.episodes.single().title)
        assertEquals("https://cdn.example/film.m3u8", detail.episodes.single().pageUrl)
    }
    @Test fun resolverPassesThroughPublicHlsAndDashButRejectsInsecureAndLoginPages() {
        val site = NetworkSite("iqiyi", "Fixture", "https://video.example/", "https://video.example/search?q={query}")
        assertEquals("https://cdn.example/episode.m3u8", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("hls", "Episode", "https://cdn.example/episode.m3u8")))
        assertEquals("https://cdn.example/episode.mpd", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("dash", "Episode", "https://cdn.example/episode.mpd")))
        assertEquals("", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("http", "Episode", "http://cdn.example/episode.mp4")))
        assertEquals("", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("login", "\u8bf7\u767b\u5f55\u540e\u89c2\u770b", "https://video.example/login/watch")))
    }
    @Test fun detailEpisodesCanComeFromEmbeddedHydrationJson() {
        val site = NetworkSite("mango", "Fixture", "https://video.example/", "https://video.example/search?q={query}")
        val page = Jsoup.parse(
            "<h1>Series</h1><script type=\"application/json\">{\"episodes\":[{\"episode_id\":1,\"title\":\"Episode A\",\"url\":\"/play/a\"},{\"episode_id\":2,\"title\":\"Episode B\",\"url\":\"/play/b\"}]}</script>",
            "https://video.example/detail/series"
        )
        val detail = NetworkCatalog.parseDetail(site, NetworkVideo("series", "Series", page.baseUri()), page)
        assertEquals(listOf("Episode A", "Episode B"), detail.episodes.map { it.title })
        assertEquals(listOf("https://video.example/play/a", "https://video.example/play/b"), detail.episodes.map { it.pageUrl })
    }
}
