package com.omniplayer.network

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in live acceptance for two user supplied single sources and two multi-source indexes. */
class MovieCatalogOnlineAcceptanceTest {
    @Test fun spiderManSearchReturnsEpisodesFromTwoSingleAndTwoMultiSources() {
        assumeTrue(System.getProperty("omni.network.onlineAcceptance") == "true")
        val sources = MovieSources.defaults.associateBy { it.id }
        val cases = listOf("dxawi", "dongli", "xhztv-dc", "xhztv-backup")
        val failures = mutableListOf<String>()

        cases.forEach { id ->
            val source = sources[id]
            if (source == null) {
                failures += "$id: source preset missing"
                return@forEach
            }
            val movies = runCatching { MovieCatalog.fetch(source, "蜘蛛侠") }
                .onFailure { failures += "$id: ${it.javaClass.simpleName}: ${it.message}" }
                .getOrDefault(emptyList())
            val matching = movies.filter { it.title.contains("蜘蛛侠") }
            if (matching.isEmpty()) {
                failures += "$id: no Spider-Man result"
                return@forEach
            }
            val playable = matching.firstNotNullOfOrNull { movie ->
                runCatching { MovieCatalog.details(movie) }.getOrNull()?.takeIf { MovieCatalog.episodes(it).isNotEmpty() }
            }
            if (playable == null) failures += "$id: matching result has no episode URL"
        }

        assertTrue("Live movie source acceptance failed: ${failures.joinToString("; ")}", failures.isEmpty())
    }
}
