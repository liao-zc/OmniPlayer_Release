package com.omniplayer.network

import com.omniplayer.network.model.NetworkVideo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkSearchResultPolicyTest {
    @Test fun supplementaryTitlesAndProviderFlagsAreIdentified() {
        assertTrue(NetworkSearchResultPolicy.isSupplementary("中国好声音 精彩片段"))
        assertFalse(NetworkSearchResultPolicy.isSupplementary("中国好声音 第三季"))
        assertTrue(NetworkSearchResultPolicy.isSupplementary("中国音乐学院上演少年包青天音乐剧"))
        assertTrue(NetworkSearchResultPolicy.isSupplementary("一带一路全球行：让世界听到中国好声音"))
        assertTrue(NetworkSearchResultPolicy.isSupplementary("我是歌手神级Live现场大合集"))
        assertTrue(NetworkSearchResultPolicy.isSupplementary("中国好声音十大盲选现场"))
        assertTrue(NetworkSearchResultPolicy.isSupplementary("【雪绘Yukie】少年包青天！！- 20261031-201334"))
        assertTrue(
            NetworkSearchResultPolicy.isSupplementaryResult(
                JSONObject().put("isTrailer", true),
                "中国好声音"
            )
        )
        assertTrue(
            NetworkSearchResultPolicy.isSupplementaryResult(
                JSONObject().put("typeName", "游戏直播"),
                "少年包青天"
            )
        )
    }

    @Test fun resultSortsUseMetadataAndKeepUnknownValuesLast() {
        val older = NetworkVideo("old", "Beta", "https://v.qq.com/old", publishedAtMs = 1_700_000_000_000L, sizeBytes = 10)
        val newer = NetworkVideo("new", "Alpha", "https://v.qq.com/new", publishedAtMs = 1_800_000_000_000L, sizeBytes = 20)
        val unknown = NetworkVideo("unknown", "Gamma", "https://v.qq.com/unknown")
        val videos = listOf(older, unknown, newer)

        assertEquals(listOf("new", "old", "unknown"), NetworkSearchResultPolicy.sort(videos, "", NetworkResultSort.Newest).map { it.id })
        assertEquals(listOf("new", "old", "unknown"), NetworkSearchResultPolicy.sort(videos, "", NetworkResultSort.Size).map { it.id })
        assertEquals(listOf("new", "old", "unknown"), NetworkSearchResultPolicy.sort(videos, "", NetworkResultSort.Name).map { it.id })
        assertEquals(listOf("old", "unknown", "new"), NetworkSearchResultPolicy.sort(videos, "Beta", NetworkResultSort.Relevance).map { it.id })
    }

    @Test fun providerMetadataParsesPublishedTimeAndFileSize() {
        val metadata = NetworkSearchResultPolicy.metadata(
            JSONObject().put("pubDate", "2026-11-26").put("fileSize", "1.5GB")
        )

        assertTrue(metadata.publishedAtMs > 0L)
        assertEquals((1.5 * 1024 * 1024 * 1024).toLong(), metadata.sizeBytes)
    }

    @Test fun varietyBonusKeywordsAreSupplementaryButMainEpisodesAreNot() {
        listOf(
            "我是歌手 第3期 纯享版",
            "中国好声音 未播片段",
            "我们的歌 加更版",
            "歌手 彩蛋",
            "声生不息 歌手专访",
            "经典名场面盘点",
            "番外篇"
        ).forEach { assertTrue(it, NetworkSearchResultPolicy.isSupplementary(it)) }
        assertFalse(NetworkSearchResultPolicy.isSupplementary("我是歌手 第3期 正片"))
        assertFalse(NetworkSearchResultPolicy.isSupplementary("中国好声音 第1期"))
    }

    @Test fun mainSeriesTitlesKeepSeasonMarkersOnly() {
        assertTrue(NetworkSearchResultPolicy.isMainSeriesTitle("中国好声音", "中国好声音第四季"))
        assertTrue(NetworkSearchResultPolicy.isMainSeriesTitle("中国好声音", "中国好声音2023"))
        assertTrue(NetworkSearchResultPolicy.isMainSeriesTitle("中国好声音", "中国好声音2019"))
        assertTrue(NetworkSearchResultPolicy.isMainSeriesTitle("中国好声音", "2020中国好声音"))
        assertTrue(NetworkSearchResultPolicy.isMainSeriesTitle("我是歌手", "我是歌手 第四季"))
        assertTrue(NetworkSearchResultPolicy.isMainSeriesTitle("现在就出发", "现在就出发 第二季"))
        assertTrue(NetworkSearchResultPolicy.isMainSeriesTitle("中国好声音", "中国好声音 第八季 第1期"))
        assertFalse(NetworkSearchResultPolicy.isMainSeriesTitle("中国好声音", "中国好声音之为你转身"))
        assertFalse(NetworkSearchResultPolicy.isMainSeriesTitle("我是歌手", "我是歌手 谁来踢馆"))
        assertFalse(NetworkSearchResultPolicy.isMainSeriesTitle("我是歌手", "我是歌手4之歌手直播间"))
        assertFalse(NetworkSearchResultPolicy.isMainSeriesTitle("我是歌手", "我是歌手音乐小屋2号"))
    }

    @Test fun preferMainSeriesHidesSpinOffCardsOnlyWhenSeasonCardsExist() {
        val videos = listOf(
            NetworkVideo("season4", "我是歌手第四季", "https://v.qq.com/4", episodeCount = 12),
            NetworkVideo("teaser", "我是歌手 谁来踢馆", "https://v.qq.com/tease"),
            NetworkVideo("live-room", "我是歌手4之歌手直播间", "https://v.qq.com/live"),
            NetworkVideo("hut", "我是歌手音乐小屋2号", "https://v.qq.com/hut"),
            NetworkVideo("clip", "我是歌手 第3期 纯享版", "https://v.qq.com/clip")
        )

        val displayed = NetworkSearchResultPolicy.preferMainSeries(videos, "我是歌手")

        assertEquals(listOf("season4"), displayed.map { it.id })
        // 没有正片季卡时保留全部卡片，避免误删用户真正要找的衍生节目。
        val noSeason = videos.drop(1)
        assertEquals(noSeason.map { it.id }, NetworkSearchResultPolicy.preferMainSeries(noSeason, "我是歌手").map { it.id })
    }

    @Test fun spinOffTitlesAreIdentified() {
        listOf(
            "我是歌手 谁来踢馆",
            "我是歌手4之歌手直播间",
            "我是歌手音乐小屋2号",
            "中国好声音宝藏版",
            "中国好声音·越剧特别季",
            "中国好声音三亚音乐节",
            "中国好声音之校园推介会",
            "中国好声音 精彩片段"
        ).forEach { assertTrue(it, NetworkSearchResultPolicy.isSpinOff(it)) }
        assertFalse(NetworkSearchResultPolicy.isSpinOff("我是歌手 第四季"))
        assertFalse(NetworkSearchResultPolicy.isSpinOff("中国好声音2023"))
    }

    @Test fun seasonsAndOfficialCollectionsOutrankSpinOffCards() {
        val videos = listOf(
            NetworkVideo("live-room", "我是歌手4之歌手直播间", "https://v.qq.com/live"),
            NetworkVideo("teaser", "我是歌手 谁来踢馆", "https://v.qq.com/tease"),
            NetworkVideo("hut", "我是歌手音乐小屋2号", "https://v.qq.com/hut"),
            NetworkVideo("season4", "我是歌手第四季", "https://v.qq.com/4", episodeCount = 12),
            NetworkVideo("season2", "我是歌手第二季", "https://v.qq.com/2", episodeCount = 12),
            NetworkVideo("season3", "我是歌手第三季", "https://v.qq.com/3", episodeCount = 12)
        )

        val ordered = NetworkSearchResultPolicy.sort(videos, "我是歌手", NetworkResultSort.Relevance)

        assertEquals(listOf("season4", "season2", "season3", "live-room", "teaser", "hut"), ordered.map { it.id })
    }
}