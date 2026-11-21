package com.omniplayer.network

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline parity contract for all built-in providers and representative search phrases. */
class NetworkSearchMatrixFixtureTest {
    private val queries = listOf("少年包青天", "我是歌手", "中国好声音")

    @Test fun everyBuiltInSiteEncodesQueryAndReturnsItsOwnOfficialFixtureResult() {
        val sites = NetworkSites.defaults.associateBy { it.id }
        val parsers: Map<String, (String) -> List<com.omniplayer.network.model.NetworkVideo>> = mapOf(
            "youku" to { query -> NetworkSiteSearchAdapters.parseYouku(youkuPayload(query)) },
            "iqiyi" to { query -> NetworkSiteSearchAdapters.parseIqiyi(iqiyiPayload(query)) },
            "tencent" to { query -> NetworkSiteSearchAdapters.parseTencent(tencentPayload(query)) },
            "mango" to { query -> NetworkSiteSearchAdapters.parseMango(mangoPayload(query)) },
            "bilibili" to { query -> NetworkSiteSearchAdapters.parseBilibili(bilibiliPayload(query)) }
        )

        assertEquals(setOf("youku", "iqiyi", "tencent", "mango", "bilibili"), parsers.keys)
        for (query in queries) for ((siteId, parse) in parsers) {
            val site = sites.getValue(siteId)
            val searchUrl = site.searchUrl(query)
            val secondPageUrl = site.searchUrl(query, 2)
            assertFalse("$siteId URL must percent-encode the query", searchUrl.contains(query))
            assertEquals("$siteId query round-trips", query, NetworkCatalog.extractSearchQuery(searchUrl))
            assertEquals("$siteId page number round-trips", 2, NetworkCatalog.extractSearchPage(secondPageUrl))
            assertTrue("$siteId page 2 must differ from page 1", searchUrl != secondPageUrl)

            val result = parse(query).single()
            assertEquals("$siteId provider identity", siteId, result.siteId)
            assertTrue("$siteId title retains query", result.title.contains(query))
            assertTrue("$siteId detail stays on official HTTPS host", NetworkCatalog.isOfficialSitePage(site, result.url))

            val episode = com.omniplayer.network.model.NetworkEpisode(
                id = "${result.id}:selected",
                title = "$query 第1集",
                pageUrl = result.url
            )
            val mediaUrl = publicMediaFixture(site, episode.pageUrl, queries.indexOf(query))
            assertTrue("$siteId/$query fixture must be public direct media", NetworkCatalog.isPublicDirectMedia(mediaUrl))
            val resolved = NetworkMediaResolver.classifyResolution(
                site,
                episode,
                EpisodeMediaResolution(mediaUrl = mediaUrl)
            )
            assertTrue("$siteId/$query selected result must resolve to the native player", resolved is ResolvedMedia.Direct)
            assertEquals("$siteId/$query selected media identity", mediaUrl, (resolved as ResolvedMedia.Direct).url)
        }
    }

    private fun publicMediaFixture(site: com.omniplayer.network.model.NetworkSite, episodeUrl: String, queryIndex: Int): String {
        val fixtureId = "${site.id}-query-$queryIndex"
        val directUrl = "https://media.example/$fixtureId.mp4?token=fixture"
        return when (site.id) {
            "youku" -> NetworkSiteSearchAdapters.parseYoukuUpsMedia(
                JSONObject().put("data", JSONObject().put("stream", JSONArray().put(
                    JSONObject().put("m3u8_url", "https://media.example/$fixtureId.m3u8?token=fixture")
                )))
            )
            "tencent" -> NetworkSiteSearchAdapters.parseTencentPublicMedia(
                """QZOutputJson={"code":0,"em":0,"vl":{"vi":[{"fn":"$fixtureId.mp4","fvkey":"fixture-key","ul":{"ui":[{"url":"https://media.example/tencent/$fixtureId"}]}}]}};"""
            )
            "bilibili" -> NetworkSiteSearchAdapters.parseBilibiliPublicMedia(
                JSONObject().put("code", 0).put("data", JSONObject().put("durl", JSONArray().put(
                    JSONObject().put("url", directUrl)
                )))
            )
            "iqiyi", "mango" -> NetworkCatalog.extractPublicMedia(
                site,
                org.jsoup.Jsoup.parse("<video src=\"$directUrl\"></video>", episodeUrl)
            )
            else -> error("Missing public-media fixture for ${site.id}")
        }
    }

    private fun youkuPayload(query: String) = JSONObject()
        .put("pageComponentList", JSONArray().put(JSONObject()
            .put("commonData", JSONObject()
                .put("showId", "fixture-show")
                .put("titleDTO", JSONObject().put("displayName", query))
                .put("leftButtonDTO", JSONObject().put("action", JSONObject()
                    .put("value", "https://v.youku.com/v_show/id_fixture.html"))))))

    private fun iqiyiPayload(query: String) = JSONObject()
        .put("data", JSONObject().put("docinfos", JSONArray().put(JSONObject()
            .put("albumDocInfo", JSONObject()
                .put("albumTitle", query).put("albumId", "fixture-album")
                .put("albumLink", "https://www.iqiyi.com/a_fixture.html")))))

    private fun tencentPayload(query: String) = JSONObject()
        .put("data", JSONObject().put("normalList", JSONObject()
            .put("itemList", JSONArray().put(JSONObject().put("videoInfo", JSONObject()
                .put("id", "fixture-video").put("title", query)
                .put("subjectDoc", JSONObject().put("id", "fixture-cover")
                    .put("videoNum", 1)
                    .put("episodeSites", JSONArray().put(JSONObject()
                        .put("episodeInfoList", JSONArray().put(JSONObject()
                            .put("id", "fixture-episode").put("title", "第1集")
                            .put("url", "https://v.qq.com/x/cover/fixture/episode.html")))))))))))

    private fun mangoPayload(query: String) = JSONObject()
        .put("data", JSONObject().put("contents", JSONArray().put(JSONObject()
            .put("type", "video").put("data", JSONArray().put(JSONObject()
                .put("id", "fixture-mango").put("title", query)
                .put("url", "https://www.mgtv.com/b/12345/fixture.html")
                .put("videoCount", 1))))))

    private fun bilibiliPayload(query: String) = JSONObject()
        .put("data", JSONObject().put("result", JSONArray().put(JSONObject()
            .put("result_type", "video").put("data", JSONArray().put(JSONObject()
                .put("bvid", "BV1fixture").put("title", query)
                .put("arcurl", "https://www.bilibili.com/video/BV1fixture")
                .put("pic", "https://i.example/fixture.jpg"))))))
}
