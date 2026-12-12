package com.omniplayer.movie

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in live acceptance for two user supplied single sources and two multi-source indexes. */
class MovieCatalogOnlineAcceptanceTest {
    @Test fun configuredSearchReturnsEpisodesFromSingleAndMultiSourceIndexes() {
        assumeTrue(System.getProperty("omni.network.onlineAcceptance") == "true")
        val query = System.getProperty("omni.movie.searchQuery").orEmpty()
        val expectedTitle = System.getProperty("omni.movie.expectedTitleFragment").orEmpty()
        assumeTrue("The test script must supply a search term and expected title fragment", query.isNotBlank() && expectedTitle.isNotBlank())
        val sources = MovieSources.defaults.associateBy { it.id }
        val cases = listOf("dongli", "apple-cms", "xhztv-dc", "shiguang")
        val failures = mutableListOf<String>()

        cases.forEach { id ->
            val source = sources[id]
            if (source == null) {
                failures += "$id: source preset missing"
                return@forEach
            }
            val movies = runCatching { MovieCatalog.fetch(source, query) }
                .onFailure { failures += "$id: ${it.javaClass.simpleName}: ${it.message}" }
                .getOrDefault(emptyList())
            val matching = movies.filter { it.title.contains(expectedTitle, ignoreCase = true) }
            if (matching.isEmpty()) {
                failures += "$id: no result matched the supplied title fragment"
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
