package com.omniplayer.network

import com.omniplayer.network.model.NetworkVideo
import org.junit.Assert.assertEquals
import org.jsoup.Jsoup
import org.junit.Test

class NetworkHomepageRecommendationsTest {
    @Test fun youkuServerRenderedHomepageSeriesLinksBecomeOfficialRecommendationCards() {
        val document = Jsoup.parse(
            """
            <div class="video-card">
              <a href="//v.youku.com/video?s=acfcaa27b7134fe1892a&amp;scm=feed">
                <img src="https://img.example/poster.jpg" alt="火场追凶" />
                <span class="video-title">火场追凶</span>
              </a>
            </div>
            <div class="video-card">
              <a href="//v.youku.com/video?s=acfcaa27b7134fe1892a"><span>播放</span></a>
            </div>
            <a href="https://example.com/?s=unrelated">其他站点</a>
            <a href="//v.youku.com/video?vid=XNjU4NzAzNTQ3Ng==">单集入口</a>
            """.trimIndent(),
            "https://www.youku.com/ku/webhome"
        )

        val videos = NetworkSearchStrategy_Youku.parseYoukuHomepageRecommendations(document)

        assertEquals(1, videos.size)
        assertEquals("火场追凶", videos.single().title)
        assertEquals("https://www.youku.com/show_page/id_acfcaa27b7134fe1892a.html", videos.single().url)
        assertEquals("https://img.example/poster.jpg", videos.single().poster)
        assertEquals("acfcaa27b7134fe1892a", videos.single().episodeCollectionId)
    }

    @Test fun youkuWebViewHomepageCardsResolveToOfficialSeriesDetailPages() {
        val source = NetworkVideo(
            id = "source",
            title = "推荐剧集",
            url = "https://v.youku.com/video?s=acfcaa27b7134fe1892a&scm=homepage",
            poster = "https://img.example/poster.jpg",
            siteId = "youku"
        )

        val recommendation = NetworkSearchStrategy_Youku.normalizeHomepageRecommendation(source)

        assertEquals("https://www.youku.com/show_page/id_acfcaa27b7134fe1892a.html", recommendation?.url)
        assertEquals("acfcaa27b7134fe1892a", recommendation?.episodeCollectionId)
        assertEquals("youku", recommendation?.siteId)
        assertEquals(null, NetworkSearchStrategy_Youku.normalizeHomepageRecommendation(
            source.copy(url = "https://www.iqiyi.com/a_other.html")
        ))
    }

    @Test fun homepageCardsAreLimitedToTheSelectedProvidersOfficialVideoPages() {
        val pages = mapOf(
            "tencent" to "https://v.qq.com/x/cover/test.html",
            "iqiyi" to "https://www.iqiyi.com/a_test.html",
            "bilibili" to "https://www.bilibili.com/video/BV1xx411c7mD",
            "mango" to "https://www.mgtv.com/b/123/456.html",
            "youku" to "https://v.youku.com/v_show/id_test.html"
        )
        val providers = NetworkSites.defaults.filter { it.id in pages.keys }
        val cards = providers.map { site ->
            NetworkVideo(site.id, "${site.name} 推荐", pages.getValue(site.id), siteId = site.id)
        }
        val unrelated = listOf(
            NetworkVideo("home", "首页", "https://v.qq.com/", siteId = "tencent"),
            NetworkVideo("other", "其他站点", "https://www.iqiyi.com/a_test.html", siteId = "youku"),
            NetworkVideo("ad", "ad", "https://www.iqiyi.com/a_ad.html", siteId = "iqiyi"),
            NetworkVideo("official", "哔哩哔哩(B站)官网", "https://www.bilibili.com/video/BV1siteHome", siteId = "bilibili")
        )

        providers.forEach { selectedSite ->
            val recommendations = filterOfficialHomepageRecommendations(selectedSite, cards + unrelated)

            assertEquals(listOf(pages.getValue(selectedSite.id)), recommendations.map { it.url })
            assertEquals(selectedSite.id, recommendations.single().siteId)
        }
    }

    @Test fun homepageRecommendationTitlesAreNormalizedAndDuplicatePagesAreRemoved() {
        val site = NetworkSites.defaults.first { it.id == "tencent" }
        val card = NetworkVideo("one", "<b> 热门   影片 </b>", "https://v.qq.com/x/cover/one.html", siteId = site.id)

        val recommendations = filterOfficialHomepageRecommendations(site, listOf(card, card.copy(id = "duplicate")))

        assertEquals(1, recommendations.size)
        assertEquals("热门 影片", recommendations.single().title)
    }
}
