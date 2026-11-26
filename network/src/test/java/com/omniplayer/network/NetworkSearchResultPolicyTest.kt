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
        assertTrue(
            NetworkSearchResultPolicy.isSupplementaryResult(
                JSONObject().put("isTrailer", true),
                "中国好声音"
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
}
