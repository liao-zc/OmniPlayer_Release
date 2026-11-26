package com.omniplayer.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkParseSourcesTest {
    @Test fun builtInTemplatesEncodeEpisodeAndTitleParameters() {
        val parser = NetworkParseSource("web", "Fixture", ParseKind.WEB_PAGE, "https://parse.example/?url={url}")
        val api = NetworkParseSource("api", "Fixture API", ParseKind.JSON_API, "https://api.example/{title}/{episode}")
        assertEquals("https://parse.example/?url=https%3A%2F%2Fvideo.example%2Fwatch%3Fid%3D1", parser.pageUrl("https://video.example/watch?id=1"))
        assertEquals("https://api.example/A+B/01%2F02", api.apiUrl("A B", "01/02"))
    }

    @Test fun automaticFallbackKeepsConfiguredOrderAndSkipsDisabledOrInvalidRows() {
        val sources = listOf(
            NetworkParseSource("cloud", "Cloud", ParseKind.CLOUD, "https://cloud.example/"),
            NetworkParseSource("first", "First", ParseKind.WEB_PAGE, "https://first.example/?url={url}"),
            NetworkParseSource("disabled", "Disabled", ParseKind.WEB_PAGE, "https://disabled.example/?url={url}", enabled = false),
            NetworkParseSource("bad", "Bad", ParseKind.WEB_PAGE, "javascript:alert(1)?url={url}"),
            NetworkParseSource("second", "Second", ParseKind.WEB_PAGE, "https://second.example/?url={url}")
        )
        assertEquals(
            listOf(
                "https://first.example/?url=https%3A%2F%2Fvideo.example%2Fwatch",
                "https://second.example/?url=https%3A%2F%2Fvideo.example%2Fwatch"
            ),
            NetworkParseSources.fallbackWebPages(
                sources, "second", explicitSelection = false, episodeUrl = "https://video.example/watch"
            )
        )
    }

    @Test fun explicitSelectionMovesChosenEnabledSourceFirstAndPreservesFallbacks() {
        val sources = listOf(
            NetworkParseSource("one", "One", ParseKind.WEB_PAGE, "https://one.example/?url={url}"),
            NetworkParseSource("two", "Two", ParseKind.WEB_PAGE, "https://two.example/?url={url}"),
            NetworkParseSource("three", "Three", ParseKind.WEB_PAGE, "https://three.example/?url={url}")
        )
        val result = NetworkParseSources.fallbackWebPages(
            sources, "two", explicitSelection = true, "https://video.example/watch"
        )
        assertEquals(3, result.size)
        assertTrue(result.first().startsWith("https://two.example/"))
        assertTrue(result[1].startsWith("https://one.example/"))
        assertTrue(result[2].startsWith("https://three.example/"))
    }

    @Test fun preferredAutomaticRouteMovesFirstWhileManualSelectionWins() {
        val sources = listOf(
            NetworkParseSource("first", "First", ParseKind.WEB_PAGE, "https://first.example/?url={url}"),
            NetworkParseSource("fast", "Fast", ParseKind.WEB_PAGE, "https://fast.example/?url={url}"),
            NetworkParseSource("last", "Last", ParseKind.WEB_PAGE, "https://last.example/?url={url}")
        )
        val automatic = NetworkParseSources.fallbackWebPages(
            sources, selectedId = "first", explicitSelection = false,
            episodeUrl = "https://video.example/watch", preferredSourceId = "fast"
        )
        val manual = NetworkParseSources.fallbackWebPages(
            sources, selectedId = "last", explicitSelection = true,
            episodeUrl = "https://video.example/watch", preferredSourceId = "fast"
        )

        assertTrue(automatic.first().startsWith("https://fast.example/"))
        assertTrue(manual.first().startsWith("https://last.example/"))
        assertEquals(3, automatic.size)
        assertEquals(3, manual.size)
    }

    @Test fun measuredProviderRoutesCanBePrioritizedWithoutDroppingFallbacks() {
        assertEquals("jx-aibox", NetworkParseSources.defaultPreferredSourceId("youku"))
        assertEquals("jx-txnq", NetworkParseSources.defaultPreferredSourceId("tencent"))
        assertEquals("jx-bingdou", NetworkParseSources.defaultPreferredSourceId("iqiyi"))
        assertEquals("jx-789", NetworkParseSources.defaultPreferredSourceId("mango"))
        assertEquals(listOf("jx-bingdou", "jx-txnq", "jx-qilin", "jx-789"), NetworkParseSources.defaultPreferredSourceIds("iqiyi"))

        val youkuRoutes = NetworkParseSources.fallbackWebPages(
            NetworkParseSources.defaults.filter { it.id != "cloud-wsyzy" },
            selectedId = "",
            explicitSelection = false,
            episodeUrl = "https://v.youku.com/v_show/id_example.html",
            preferredSourceIds = NetworkParseSources.defaultPreferredSourceIds("youku")
        )
        assertTrue(youkuRoutes[0].startsWith("https://aibox.eu.org/"))
        assertTrue(youkuRoutes[1].startsWith("https://bfq.txnp.cn/"))

        val iqiyiRoutes = NetworkParseSources.fallbackWebPages(
            NetworkParseSources.defaults,
            selectedId = "",
            explicitSelection = false,
            episodeUrl = "https://www.iqiyi.com/v_example.html",
            preferredSourceIds = NetworkParseSources.defaultPreferredSourceIds("iqiyi")
        )
        assertTrue(iqiyiRoutes[0].startsWith("https://bd.jx.cn/"))
        assertTrue(iqiyiRoutes[1].startsWith("https://bfq.txnp.cn/"))

        val routes = NetworkParseSources.fallbackWebPages(
            NetworkParseSources.defaults.filter { it.id != "cloud-wsyzy" },
            selectedId = "",
            explicitSelection = false,
            episodeUrl = "https://v.qq.com/x/cover/example.html",
            preferredSourceId = NetworkParseSources.defaultPreferredSourceId("tencent").orEmpty()
        )

        assertTrue(routes.first().startsWith("https://bfq.txnp.cn/player"))
        assertEquals(7, routes.size)

        val mangoRoutes = NetworkParseSources.fallbackWebPages(
            NetworkParseSources.defaults,
            selectedId = "",
            explicitSelection = false,
            episodeUrl = "https://www.mgtv.com/b/123/456.html",
            preferredSourceIds = NetworkParseSources.defaultPreferredSourceIds("mango")
        )
        assertTrue(mangoRoutes[0].startsWith("https://jiexi.789jiexi.com/"))
        assertTrue(mangoRoutes[1].startsWith("https://bfq.txnp.cn/"))
        assertTrue(mangoRoutes[2].startsWith("https://bd.jx.cn/"))
        assertEquals(7, mangoRoutes.size)
    }

    @Test fun importedTextAcceptsWebAndApiTemplatesButRejectsIncompleteOrUnsafeEntries() {
        val imported = NetworkParseSources.parseImported(
            """
            # name | type | URL
            Web Parser | web | https://web.example/?url=
            JSON API | json | https://api.example/?title={title}&episode={episode}
            Missing URL | web | javascript:alert(1)
            Incomplete API | json | https://api.example/search
            """.trimIndent()
        )
        assertEquals(listOf(ParseKind.WEB_PAGE, ParseKind.JSON_API), imported.map { it.kind })
        assertEquals("https://web.example/?url={url}", imported.first().endpoint)
        assertEquals(2, imported.size)
    }

    @Test fun importedJsonUsesEndpointAliasesAndDropsMalformedRows() {
        val imported = NetworkParseSources.parseImported(
            """[
              {"name":"Valid","kind":"web","endpoint":"https://valid.example/?url={url}"},
              {"name":"Alias","kind":"json","api":"https://api.example/?title={title}&episode={episode}"},
              {"name":"Unsafe","kind":"web","url":"javascript:alert(1)?url={url}"}
            ]"""
        )
        assertEquals(2, imported.size)
        assertEquals("Valid", imported[0].name)
        assertEquals(ParseKind.JSON_API, imported[1].kind)
    }

    @Test fun actualAttemptNumberIgnoresEnabledCloudAndApiSources() {
        val pages = NetworkParseSources.fallbackWebPages(
            listOf(
                NetworkParseSource("cloud", "Cloud", ParseKind.CLOUD, "https://cloud.example/"),
                NetworkParseSource("api", "API", ParseKind.JSON_API, "https://api.example/{title}/{episode}"),
                NetworkParseSource("first", "First", ParseKind.WEB_PAGE, "https://first.example/?url={url}"),
                NetworkParseSource("second", "Second", ParseKind.WEB_PAGE, "https://second.example/?url={url}")
            ),
            selectedId = "second", explicitSelection = true,
            episodeUrl = "https://video.example/watch"
        )
        assertEquals(1, NetworkParseSources.attemptNumber(pages, pages.first()))
        assertEquals(2, NetworkParseSources.attemptNumber(pages, pages.last()))
    }

    @Test fun visibleLineLabelsAreOneBasedAndStable() {
        assertEquals("线路1 · Default", NetworkParseSources.lineLabel(0, "Default"))
        assertEquals("线路8 · Parser", NetworkParseSources.lineLabel(7, "Parser"))
    }

    @Test fun wsyzyChoicesMatchTheWebsiteInterfaceListAndUseZeroBasedLabels() {
        val choices = NetworkParseSources.choicesForSite(NetworkParseSources.defaults, "wsyzy")
        assertEquals(7, choices.size)
        assertEquals(
            listOf("臻享解析", "LX解析", "七哥解析", "TXNP解析", "789解析", "冰豆解析", "麒麟解析"),
            choices.map { it.name }
        )
        assertEquals("接口0 臻享解析", NetworkParseSources.choiceLabel("wsyzy", 0, choices.first()))
        assertEquals("接口6 麒麟解析", NetworkParseSources.choiceLabel("wsyzy", 6, choices.last()))
    }
}
