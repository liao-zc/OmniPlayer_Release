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
        assertTrue(requestedUrl.contains("ac=list&"))
        assertEquals(4, results.size)
        assertEquals("现在就出发 第四季", results.last().title)
        assertEquals("wsyzy", results.last().siteId)
        assertTrue(results.last().url.endsWith("vodId=show-4"))
        assertTrue(results.first().poster.startsWith("https://"))
    }

    @Test
    fun freshSearchCacheSkipsSlowApiRequest() {
        val query = "fixture-timeout-query"
        val body = """{"list":[{"id":"cached-1","name":"缓存剧集 第1季"}]}"""
        val cached = NetworkCloudLibrary.searchVideos(query) { body }

        val returned = NetworkCloudLibrary.searchVideos(query) { throw SocketTimeoutException("fixture timeout") }

        assertEquals(cached, returned)
        assertFalse(returned.isEmpty())
    }

    @Test
    fun expiredSearchCacheStillProvidesResultsWhenApiTimesOut() {
        val query = "fixture-stale-timeout-query"
        val body = """{"list":[{"id":"stale-1","name":"缓存剧集 第1季"}]}"""
        var now = 1_000L
        val cached = NetworkCloudLibrary.searchVideos(query, 1, { body }, { now })

        now += 16 * 60_000L
        val returned = NetworkCloudLibrary.searchVideos(query, 1, { throw SocketTimeoutException("fixture timeout") }, { now })

        assertEquals(cached, returned)
        assertFalse(returned.isEmpty())
    }

    @Test
    fun searchPagesHaveIndependentCacheKeysAndRequests() {
        val requestedPages = mutableListOf<Int>()
        val pageOne = NetworkCloudLibrary.searchVideos("paged-fixture", 1) { url ->
            requestedPages += Regex("[?&]pg=(\\d+)").find(url)!!.groupValues[1].toInt()
            """{"list":[{"id":"page-1","name":"第一页结果"}]}"""
        }
        val pageTwo = NetworkCloudLibrary.searchVideos("paged-fixture", 2) { url ->
            requestedPages += Regex("[?&]pg=(\\d+)").find(url)!!.groupValues[1].toInt()
            """{"list":[{"id":"page-2","name":"第二页结果"}]}"""
        }

        assertEquals(listOf(1, 2), requestedPages)
        assertEquals("page-1", pageOne.single().id)
        assertEquals("page-2", pageTwo.single().id)
    }

    @Test
    fun allNetworkSearchPaginationUsesApiMetadataInsteadOfNonEmptyResults() {
        val first = NetworkCloudLibrary.searchPage("metadata-page-fixture", 1, { url ->
            assertTrue(url.endsWith("&pg=1"))
            """{"page":1,"pagecount":2,"limit":2,"total":3,"list":[
                {"id":"first-a","name":"第一条"},{"id":"first-b","name":"第二条"}]}"""
        }, { 1_000L })
        val last = NetworkCloudLibrary.searchPage("metadata-page-fixture", 2, { url ->
            assertTrue(url.endsWith("&pg=2"))
            """{"page":2,"pagecount":2,"limit":2,"total":3,"list":[{"id":"last","name":"末页结果"}]}"""
        }, { 1_000L })

        assertTrue(first.hasNext)
        assertFalse(last.hasNext)
        assertEquals(1, first.page)
    }

    @Test
    fun emptySearchPageDoesNotClaimAnotherPage() {
        val result = NetworkCloudLibrary.parseSearchPageResponse(
            """{"page":4,"pagecount":8,"list":[]}""", requestedPage = 4
        )
        assertFalse(result.hasNext)
    }

    @Test
    fun blankSearchDoesNotCallApi() {
        val results = NetworkCloudLibrary.searchVideos("  ") {
            throw AssertionError("blank search must not request API")
        }

        assertTrue(results.isEmpty())
    }
}
