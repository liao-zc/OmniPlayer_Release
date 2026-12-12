package com.omniplayer.network

import com.omniplayer.network.model.NetworkVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkCloudSeriesFallbackTest {
    @Test
    fun appendsMatchingCloudCatalogRowsWhenOfficialSearchHasNoSeries() {
        val official = NetworkSiteSearchAdapters.SearchPage(
            videos = listOf(video("official-clip", "中国好声音精彩片段", "tencent"))
        )
        val cloud = NetworkCloudLibrary.SearchPage(
            videos = listOf(
                video("cloud-series", "中国好声音 第一季", "wsyzy"),
                video("unrelated", "我是歌手", "wsyzy")
            ),
            page = 1,
            hasNext = true
        )

        val result = NetworkSiteSearchAdapters.supplementWithCloudSeries(
            "tencent", "中国好声音", official, cloud
        )

        assertEquals(listOf("cloud-series", "official-clip"), result.videos.map(NetworkVideo::id))
        assertEquals("wsyzy", result.videos.first().siteId)
        assertEquals("tencent", result.videos.first().searchSiteId)
        assertTrue(result.hasNext)
    }

    @Test
    fun keepsOfficialCompleteCollectionWithoutAddingCloudDuplicate() {
        val official = NetworkSiteSearchAdapters.SearchPage(
            videos = listOf(video("official-series", "少年包青天", "mango").copy(
                episodeCollectionId = "collection-1",
                episodeCount = 2,
                episodes = listOf(
                    episode("official-series:1", "第1集"),
                    episode("official-series:2", "第2集")
                )
            ))
        )
        val cloud = NetworkCloudLibrary.SearchPage(
            videos = listOf(video("cloud-series", "少年包青天", "wsyzy")),
            page = 1,
            hasNext = false
        )

        val result = NetworkSiteSearchAdapters.supplementWithCloudSeries(
            "mango", "少年包青天", official, cloud
        )

        assertEquals(listOf("official-series"), result.videos.map(NetworkVideo::id))
        assertFalse(result.hasNext)
    }

    @Test
    fun hydratesUnhydratedMainSeriesFromTheSharedCatalog() {
        val official = NetworkSiteSearchAdapters.SearchPage(
            videos = listOf(video("official-series", "中国好声音 第一季", "tencent").copy(
                episodeCollectionId = "collection-1",
                episodeCount = 12
            ))
        )
        val cloud = NetworkCloudLibrary.SearchPage(
            videos = listOf(video("cloud-series", "中国好声音 第一季", "wsyzy")),
            page = 1,
            hasNext = false
        )

        val result = NetworkSiteSearchAdapters.supplementWithCloudSeries(
            "tencent", "中国好声音", official, cloud
        )

        assertEquals(listOf("cloud-series", "official-series"), result.videos.map(NetworkVideo::id))
    }

    @Test
    fun supplementsWhenOfficialOnlyReturnsSpinOffCollections() {
        // 爱奇艺只返回衍生特辑（如“我是歌手之天后归来”），即使集数完整也必须补齐正片季卡。
        val official = NetworkSiteSearchAdapters.SearchPage(
            videos = listOf(video("spin-off", "我是歌手之天后归来", "iqiyi").copy(
                episodeCollectionId = "collection-1",
                episodeCount = 22,
                episodes = (1..22).map { episode("spin-off:$it", "第${it}集") }
            ))
        )
        val cloud = NetworkCloudLibrary.SearchPage(
            videos = listOf(video("cloud-series", "我是歌手 第四季", "wsyzy")),
            page = 1,
            hasNext = false
        )

        val result = NetworkSiteSearchAdapters.supplementWithCloudSeries(
            "iqiyi", "我是歌手", official, cloud
        )

        assertEquals(listOf("cloud-series", "spin-off"), result.videos.map(NetworkVideo::id))
    }

    @Test
    fun rejectsShortReverseAndUnrelatedTitleMatches() {
        val official = NetworkSiteSearchAdapters.SearchPage()
        val cloud = NetworkCloudLibrary.SearchPage(
            videos = listOf(
                video("short", "中", "wsyzy"),
                video("different", "我是歌手", "wsyzy"),
                video("embedded-query", "今日重温中国好声音", "wsyzy")
            ),
            page = 2,
            hasNext = true
        )

        val result = NetworkSiteSearchAdapters.supplementWithCloudSeries(
            "bilibili", "中国好声音", official, cloud
        )

        assertTrue(result.videos.isEmpty())
        assertTrue(result.hasNext)
    }

    @Test
    fun discardsUnrelatedOfficialCardsBeforeAddingMatchingCatalogResults() {
        val official = NetworkSiteSearchAdapters.filterRelevantSearchResults(
            "中国好声音",
            NetworkSiteSearchAdapters.SearchPage(videos = listOf(
                video("unrelated", "包青天", "tencent"),
                video("matching", "中国好声音 2022", "tencent")
            ))
        )
        val result = NetworkSiteSearchAdapters.supplementWithCloudSeries(
            "tencent",
            "中国好声音",
            official,
            NetworkCloudLibrary.SearchPage(
                videos = listOf(video("catalog", "中国好声音 第一季", "wsyzy")),
                page = 1,
                hasNext = false
            )
        )

        assertEquals(listOf("catalog", "matching"), result.videos.map(NetworkVideo::id))
    }

    @Test
    fun supplementsEveryBuiltInProviderAndRejectsShortQueries() {
        val official = NetworkSiteSearchAdapters.SearchPage()
        val cloud = NetworkCloudLibrary.SearchPage(
            videos = listOf(video("cloud", "中国好声音", "wsyzy")),
            page = 1,
            hasNext = false
        )

        assertEquals("cloud", NetworkSiteSearchAdapters.supplementWithCloudSeries(
            "youku", "中国好声音", official, cloud
        ).videos.single().id)
        assertTrue(NetworkSiteSearchAdapters.supplementWithCloudSeries(
            "tencent", "中", official, cloud
        ).videos.isEmpty())
    }

    private fun video(id: String, title: String, siteId: String) = NetworkVideo(
        id = id,
        title = title,
        url = "https://example.test/$id",
        siteId = siteId
    )

    private fun episode(id: String, title: String) = com.omniplayer.network.model.NetworkEpisode(
        id = id,
        title = title,
        pageUrl = "https://example.test/$id"
    )
}
