package com.omniplayer.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkUserScriptMetadataTest {
    @Test
    fun parsesDocumentStartMatchIncludeAndRemoteRequires() {
        val metadata = UserScriptMetadata.parse(
            """
            // ==UserScript==
            // @match        https://video.example/*
            // @include      https://player.example/*
            // @require      https://cdn.example/helper.js
            // @require      file:///ignored.js
            // @run-at        document-start
            // ==/UserScript==
            console.log('ready');
            """.trimIndent()
        )

        assertTrue(metadata.runAtStart)
        assertEquals(
            listOf("https://video.example/*", "https://player.example/*"),
            metadata.matches
        )
        assertEquals(listOf("https://cdn.example/helper.js"), metadata.requires)
    }

    @Test
    fun defaultsToDocumentEndWithoutAUserscriptHeader() {
        val metadata = UserScriptMetadata.parse("console.log('plain script');")

        assertTrue(!metadata.runAtStart)
        assertTrue(metadata.matches.isEmpty())
        assertTrue(metadata.requires.isEmpty())
    }
}
