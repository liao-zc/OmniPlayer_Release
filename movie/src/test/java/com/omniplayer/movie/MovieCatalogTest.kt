package com.omniplayer.movie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MovieCatalogTest {
    @Test fun libraryIdentityIncludesProviderWhenDifferentSourcesReuseAnId() {
        val first = MovieItem("42", "蜘蛛侠", "", "源一", "api-one", provider = MovieApiProvider("one", "源一", "api-one", "config", 1))
        val second = MovieItem("42", "蜘蛛侠", "", "源二", "api-two", provider = MovieApiProvider("two", "源二", "api-two", "config", 1))
        assertNotEquals(first.recordKey, second.recordKey)
    }

    @Test fun parsesStandardCmsRowsAndVodPlayLines() {
        val items = MovieCatalog.parseRows(
            """{"code":1,"list":[{"vod_id":"42","vod_name":"蜘蛛侠","vod_pic":"https://img.test/poster.jpg","vod_play_from":"线路一\u0024\u0024\u0024线路二","vod_play_url":"正片\u0024https://media.test/a.m3u8#第2集\u0024https://media.test/b.m3u8\u0024\u0024\u0024备用\u0024https://media.test/c.mp4"}]}""",
            "测试源", "https://api.test/provide/vod/"
        )
        assertEquals(1, items.size)
        assertEquals("蜘蛛侠", items.single().title)
        assertEquals(3, MovieCatalog.episodes(items.single()).size)
        assertEquals("https://media.test/a.m3u8", MovieCatalog.episodes(items.single()).first().second.substringAfter('|'))
    }

    @Test fun rejectsRowsWithoutStableIdOrTitle() {
        val items = MovieCatalog.parseRows(
            """{"list":[{"vod_id":"1","vod_name":"有效"},{"vod_id":"2"},{"vod_name":"无ID"}]}""",
            "源", "https://api.test/"
        )
        assertEquals(listOf("有效"), items.map { it.title })
    }

    @Test fun presetsContainAtLeastTwoSingleAndMultiSources() {
        assertTrue(MovieSources.defaults.count { it.id !in setOf("yh", "yh-backup", "xiaosa", "xhztv-dc", "xhztv-backup", "shiguang") } >= 2)
        assertTrue(MovieSources.defaults.count { it.id in setOf("yh", "yh-backup", "xiaosa", "xhztv-dc", "xhztv-backup", "shiguang") } >= 2)
    }

    @Test fun replacesCmsListActionAndEncodesSearchTerm() {
        assertEquals(
            "https://api.test/vod?token=abc&ac=videolist&wd=%E8%9C%98%E8%9B%9B%E4%BE%A0",
            MovieCatalog.withQuery("https://api.test/vod?ac=list&token=abc", "videolist", mapOf("wd" to "蜘蛛侠"))
        )
    }

    @Test fun stripsBomAndHashCommentLinesFromProviderConfig() {
        val json = MovieCatalog.normalizeConfig("\uFEFF{\n  \"sites\": [],\n  # provider comment\n  // legacy comment\n  \"lives\": []\n}")
        assertEquals("{\n  \"sites\": [],\n  \"lives\": []\n}", json)
    }
}
