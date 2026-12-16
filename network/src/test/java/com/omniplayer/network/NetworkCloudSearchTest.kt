package com.omniplayer.network

import java.net.SocketTimeoutException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkCloudSearchTest {
    @After
    fun clearCache() = NetworkCloudLibrary.clearSearchCache()

    @Test
    fun searchesTheSharedPublicVodCatalogAndKeepsStableVideoIdentity() {
        val query = "\u73b0\u5728\u5c31\u51fa\u53d1"
        val body = """{"list":[
            {"id":"show-1","name":"\u73b0\u5728\u5c31\u51fa\u53d1 \u7b2c\u4e00\u5b63","pic":"//img.example/1.jpg"},
            {"id":"show-2","name":"\u73b0\u5728\u5c31\u51fa\u53d1 \u7b2c\u4e8c\u5b63"},
            {"id":"show-3","name":"\u73b0\u5728\u5c31\u51fa\u53d1 \u7b2c\u4e09\u5b63"},
            {"id":"show-4","name":"\u73b0\u5728\u5c31\u51fa\u53d1 \u7b2c\u56db\u5b63"},
            {"id":"show-4","name":"duplicate"},
            {"id":"","name":"missing id"}
        ]}"""
        var requestedUrl = ""

        val results = NetworkCloudLibrary.searchVideos(query) { url ->
            requestedUrl = url
            body
        }

        assertTrue(requestedUrl.startsWith(NetworkCloudLibrary.API))
        assertTrue(requestedUrl.contains("ac=list&pg=1&wd=%E7%8E%B0%E5%9C%A8%E5%B0%B1%E5%87%BA%E5%8F%91&limit=100"))
        assertEquals(4, results.size)
        assertEquals("show-4", results.last().id)
        assertEquals("wsyzy", results.last().siteId)
        assertTrue(results.last().url.endsWith("vodId=show-4"))
        assertTrue(results.first().poster.startsWith("https://"))
    }

    @Test
    fun journeyToTheWestUsesTheSamePublicCatalogRoute() {
        val query = "\u897f\u6e38\u8bb0"
        var requestedUrl = ""

        val results = NetworkCloudLibrary.searchVideos(query) { url ->
            requestedUrl = url
            """{"list":[{"id":"journey-1","name":"\u897f\u6e38\u8bb0"}]}"""
        }

        assertEquals(
            "${NetworkCloudLibrary.API}?ac=list&pg=1&wd=%E8%A5%BF%E6%B8%B8%E8%AE%B0&limit=100",
            requestedUrl
        )
        assertEquals("journey-1", results.single().id)
        assertEquals("\u897f\u6e38\u8bb0", results.single().title)
    }

    @Test
    fun detailLookupUsesTheSamePublicCatalogAsSearch() {
        assertEquals("https://api.juliang.live/api/provide/vod/", NetworkCloudLibrary.API)
    }

    @Test
    fun homepageRecommendationsUseTheCatalogBrowseEndpoint() {
        var requestedUrl = ""
        val page = NetworkCloudLibrary.recommendationPage(2) { url ->
            requestedUrl = url
            """{"pagecount":3,"list":[{"vod_id":"recommend-1","vod_name":"Recommended film","vod_pic":"https://img.example/poster.jpg"}]}"""
        }

        assertEquals("${NetworkCloudLibrary.API}?ac=list&pg=2&limit=100", requestedUrl)
        assertEquals(2, page.page)
        assertTrue(page.hasNext)
        assertEquals("Recommended film", page.videos.single().title)
        assertEquals("wsyzy", page.videos.single().siteId)
    }

    @Test
    fun parsesPublicCatalogEpisodeRowsAsDirectPlayableMedia() {
        val episodes = NetworkCloudLibrary.parseEpisodes(
            "第 1 集\$https://media.example/one.m3u8#第 2 集\$https://media.example/two.m3u8"
        )

        assertEquals(listOf("第 1 集", "第 2 集"), episodes.map { it.name })
        assertEquals("https://media.example/one.m3u8", episodes.first().url)
    }

    @Test
    fun keepsEveryCatalogPlaybackSourceAsASeparateEpisodeGroup() {
        val groups = NetworkCloudLibrary.parseEpisodeGroups(
            "jlm3u8\$\$\$jlplayer",
            "播放\$https://media.example/episode.m3u8\$\$\$播放\$https://player.example/episode"
        )

        assertEquals(listOf("jlm3u8", "jlplayer"), groups.map { it.name })
        assertEquals("https://media.example/episode.m3u8", groups[0].episodes.single().url)
        assertEquals("https://player.example/episode", groups[1].episodes.single().url)
    }

    @Test
    fun extractsEveryDirectManifestFromTheCatalogPlayerPage() {
        val sources = NetworkCloudLibrary.parsePlaybackPageSources(
            """{"sources":[{"id":"smart","url":"https://media.example/smart.m3u8","label":"自动"},{"id":"line2","url":"https://media.example/line2.m3u8","label":"线路2"}],"rules":[{"sourceId":"smart","srcId":"https://media.example/smart.m3u8"}]}"""
        )

        assertEquals(listOf("自动", "线路2"), sources.map { it.name })
        assertEquals(listOf("https://media.example/smart.m3u8", "https://media.example/line2.m3u8"), sources.map { it.url })
    }

    @Test
    fun standaloneClipLookupRequiresAnExactTitleIdentity() {
        assertTrue(
            NetworkCloudLibrary.hasExactEpisodeTitleIdentity(
                "中国好声音：见证人刘德华携众学员演唱《中国人》",
                "中国好声音 见证人刘德华携众学员演唱《中国人》"
            )
        )
        assertFalse(
            NetworkCloudLibrary.hasExactEpisodeTitleIdentity(
                "中国音乐学院上演少年包青天音乐剧",
                "少年包青天"
            )
        )
        assertFalse(NetworkCloudLibrary.hasExactEpisodeTitleIdentity("歌手", "歌手"))
    }

    @Test
    fun standaloneClipSearchChecksEpisodeAndSeriesTitlesWithoutDuplicates() {
        assertEquals(
            listOf("中国好声音 见证人刘德华携众学员演唱《中国人》", "中国好声音"),
            NetworkCloudLibrary.exactTitleSearchQueries(
                " 中国好声音 见证人刘德华携众学员演唱《中国人》 ",
                "中国好声音"
            )
        )
        assertEquals(
            listOf("少年包青天"),
            NetworkCloudLibrary.exactTitleSearchQueries("少年包青天", "少年包青天")
        )
    }

    @Test
    fun freshSearchCacheSkipsSlowRequest() {
        val query = "fixture-timeout-query"
        val body = """{"list":[{"id":"cached-1","name":"Cached title"}]}"""
        val cached = NetworkCloudLibrary.searchVideos(query) { body }

        val returned = NetworkCloudLibrary.searchVideos(query) { throw SocketTimeoutException("fixture timeout") }

        assertEquals(cached, returned)
        assertFalse(returned.isEmpty())
    }

    @Test
    fun expiredCacheStillProvidesResultsWhenRequestTimesOut() {
        val query = "fixture-stale-timeout-query"
        val body = """{"list":[{"id":"stale-1","name":"Cached title"}]}"""
        var now = 1_000L
        val cached = NetworkCloudLibrary.searchVideos(query, 1, { body }, { now })

        now += 13 * 60 * 60_000L
        val returned = NetworkCloudLibrary.searchVideos(query, 1, { throw SocketTimeoutException("fixture timeout") }, { now })

        assertEquals(cached, returned)
        assertFalse(returned.isEmpty())
    }

    @Test
    fun paginationSlicesOneCachedSuggestionResultSet() {
        var requestCount = 0
        val body = """{"list":[${(1..10).joinToString(",") { "{\"id\":\"item-$it\",\"name\":\"Title $it\"}" }}]}"""
        val pageOne = NetworkCloudLibrary.searchVideos("paged-fixture", 1) { requestCount++; body }
        val pageTwo = NetworkCloudLibrary.searchVideos("paged-fixture", 2) { requestCount++; body }

        assertEquals(1, requestCount)
        assertEquals((1..8).map { "item-$it" }, pageOne.map { it.id })
        assertEquals(listOf("item-9", "item-10"), pageTwo.map { it.id })
    }

    @Test
    fun paginationReportsNextPageFromCachedResultCount() {
        val body = """{"list":[${(1..10).joinToString(",") { "{\"id\":\"page-$it\",\"name\":\"Title $it\"}" }}]}"""
        val first = NetworkCloudLibrary.searchPage("metadata-page-fixture", 1, { body }, { 1_000L })
        val last = NetworkCloudLibrary.searchPage("metadata-page-fixture", 2, { body }, { 1_000L })

        assertTrue(first.hasNext)
        assertFalse(last.hasNext)
        assertEquals(1, first.page)
        assertEquals(2, last.page)
    }

    @Test
    fun blankSearchDoesNotCallEndpoint() {
        val results = NetworkCloudLibrary.searchVideos("  ") {
            throw AssertionError("blank search must not request API")
        }

        assertTrue(results.isEmpty())
    }
}
