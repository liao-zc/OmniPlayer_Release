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
    fun searchApiFixtureReturnsAllFourSeriesWithEncodedRequestAndStableIdentity() {
        val query = "现在就出发"
        val body = """{"list":[
            {"id":"show-1","name":"现在就出发 第一季","pic":"//img.example/1.jpg"},
            {"id":"show-2","name":"现在就出发 第二季"},
            {"id":"show-3","name":"现在就出发 第三季"},
            {"id":"show-4","name":"现在就出发 第四季"},
            {"id":"show-4","name":"重复结果"},
            {"id":"","name":"无 ID 结果"}
        ]}"""
        var requestedUrl = ""

        val results = NetworkCloudLibrary.searchVideos(query) { url ->
            requestedUrl = url
            body
        }

        assertTrue(requestedUrl.contains("wd=%E7%8E%B0%E5%9C%A8%E5%B0%B1%E5%87%BA%E5%8F%91"))
        assertEquals(4, results.size)
        assertEquals("现在就出发 第四季", results.last().title)
        assertEquals("wsyzy", results.last().siteId)
        assertTrue(results.last().url.endsWith("vodId=show-4"))
        assertTrue(results.first().poster.startsWith("https://"))
    }

    @Test
    fun cachedSearchResultsSurviveApiTimeout() {
        val query = "fixture-timeout-query"
        val body = """{"list":[{"id":"cached-1","name":"缓存剧集 第1季"}]}"""
        val cached = NetworkCloudLibrary.searchVideos(query) { body }

        val returned = NetworkCloudLibrary.searchVideos(query) { throw SocketTimeoutException("fixture timeout") }

        assertEquals(cached, returned)
        assertFalse(returned.isEmpty())
    }

    @Test
    fun blankSearchDoesNotCallApi() {
        val results = NetworkCloudLibrary.searchVideos("  ") {
            throw AssertionError("blank search must not request API")
        }

        assertTrue(results.isEmpty())
    }
}
