package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkEpisodeDisplayTest {
    @Test fun fourScriptFirstProvidersSkipSlowPageAndCloudProbesInAutomaticMode() {
        listOf("youku", "iqiyi", "tencent", "mango").forEach { siteId ->
            assertTrue(NetworkNormalVideoProcessor.prefersSiteScriptFirst(siteId))
        }
        assertFalse(NetworkNormalVideoProcessor.prefersSiteScriptFirst("bilibili"))
    }

    @Test fun numericEpisodeLabelsUseTheStandardChineseFormat() {
        assertEquals("少年包青天 - 第31集", NetworkEpisodeDisplay.title("少年包青天", episode("31")))
    }

    @Test fun chineseAndArabicEpisodeNumbersShareOneDisplayFormat() {
        assertEquals("少年包青天 - 第31集", NetworkEpisodeDisplay.title("少年包青天", episode("第三十一集")))
        assertEquals("少年包青天 - 第31集", NetworkEpisodeDisplay.title("少年包青天", episode("少年包青天 第31集")))
        assertEquals("少年包青天 - 第31集", NetworkEpisodeDisplay.title("", episode("少年包青天 31集")))
    }

    @Test fun mixedProviderLabelsUseTheSeriesNameEmbeddedInEpisodeTitles() {
        val episodes = listOf(episode("少年包青天 第26集"), episode("31"), episode("32"))
        val series = NetworkEpisodeDisplay.normalizeSeriesTitle("同步多端观看记录", episodes)

        assertEquals("少年包青天", series)
        assertEquals("少年包青天 - 第31集", NetworkEpisodeDisplay.title(series, episodes[1]))
    }

    @Test fun selectedCloudSearchResultRemainsCanonicalWhenEpisodeMetadataContainsDatePrefixes() {
        val selectedTitle = "现在就出发 第四季"
        val episodes = listOf(
            episode("20261010第1期上·捣蛋鱼医生纯享"),
            episode("20261010第1期下"),
            episode("20261017第2期上")
        )

        val series = NetworkEpisodeDisplay.normalizeSeriesTitle(selectedTitle, episodes, preferSelectedSeries = true)

        assertEquals(selectedTitle, series)
        assertEquals(
            "现在就出发 第四季 - 20261010 第1集 · 上·捣蛋鱼医生纯享",
            NetworkEpisodeDisplay.title(series, episodes[0], preferSelectedSeries = true)
        )
        assertEquals("现在就出发 第四季 - 20261010 第1集 · 下", NetworkEpisodeDisplay.title(series, episodes[1], preferSelectedSeries = true))
    }

    @Test fun selectedCloudEpisodeKeepsDateOnlyLabelNeededToDistinguishEpisodes() {
        assertEquals(
            "喜人奇妙夜 - 20240802下",
            NetworkEpisodeDisplay.title("喜人奇妙夜", episode("20240802下"), preferSelectedSeries = true)
        )
    }

    @Test fun seriesPrefixIsNotDuplicated() {
        assertEquals("少年包青天 - 第1集", NetworkEpisodeDisplay.title("少年包青天", episode("少年包青天 第1集")))
    }

    @Test fun vipMarkerIsAlwaysAConsistentSuffix() {
        assertEquals("少年包青天 - 第2集 VIP", NetworkEpisodeDisplay.title("少年包青天", episode("第2集", vip = true)))
    }

    @Test fun automaticSourceModeIgnoresRememberedLineAndTriesEveryEnabledParserInOrder() {
        val sources = sources()
        assertEquals(
            listOf("https://one.example/?url=https%3A%2F%2Fvideo.example%2Fep", "https://two.example/?url=https%3A%2F%2Fvideo.example%2Fep"),
            NetworkParseSources.fallbackWebPages(sources, "two", false, "https://video.example/ep")
        )
    }

    @Test fun manuallySelectedParserRunsFirstThenFallsThroughToOtherEnabledParsers() {
        val urls = NetworkParseSources.fallbackWebPages(sources(), "two", true, "https://video.example/ep")
        assertEquals(
            listOf(
                "https://two.example/?url=https%3A%2F%2Fvideo.example%2Fep",
                "https://one.example/?url=https%3A%2F%2Fvideo.example%2Fep"
            ),
            urls
        )
    }

    @Test fun failedCloudSelectionFallsThroughToEveryEnabledWebParser() {
        val urls = NetworkParseSources.fallbackWebPages(sources(), "cloud", true, "https://video.example/ep")

        assertEquals(
            listOf(
                "https://one.example/?url=https%3A%2F%2Fvideo.example%2Fep",
                "https://two.example/?url=https%3A%2F%2Fvideo.example%2Fep"
            ),
            urls
        )
    }

    @Test fun parserNamesAreNumberedByTheirOrderedPosition() {
        assertEquals("线路3 · 清晰解析", NetworkParseSources.lineLabel(2, "清晰解析"))
    }

    private fun sources() = listOf(
        NetworkParseSource("cloud", "云端", ParseKind.CLOUD, "https://cloud.example"),
        NetworkParseSource("one", "第一源", ParseKind.WEB_PAGE, "https://one.example/?url={url}"),
        NetworkParseSource("two", "第二源", ParseKind.WEB_PAGE, "https://two.example/?url={url}"),
        NetworkParseSource("disabled", "停用源", ParseKind.WEB_PAGE, "https://disabled.example/?url={url}", enabled = false)
    )

    private fun episode(title: String, vip: Boolean = false) = NetworkEpisode("id", title, "https://video.example/episode", vip)
}
