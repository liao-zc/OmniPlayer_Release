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
            assertFalse("$siteId URL must percent-encode the query", searchUrl.contains(query))
            assertEquals("$siteId query round-trips", query, NetworkCatalog.extractSearchQuery(searchUrl))

            val result = parse(query).single()
            assertEquals("$siteId provider identity", siteId, result.siteId)
            assertTrue("$siteId title retains query", result.title.contains(query))
            assertTrue("$siteId detail stays on official HTTPS host", NetworkCatalog.isOfficialSitePage(site, result.url))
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
