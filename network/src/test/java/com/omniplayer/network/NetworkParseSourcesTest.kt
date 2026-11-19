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

    @Test fun visibleLineLabelsAreOneBasedAndStable() {
        assertEquals("线路1 · Default", NetworkParseSources.lineLabel(0, "Default"))
        assertEquals("线路8 · Parser", NetworkParseSources.lineLabel(7, "Parser"))
    }
}
