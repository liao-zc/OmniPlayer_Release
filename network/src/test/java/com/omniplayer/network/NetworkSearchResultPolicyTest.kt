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
}
