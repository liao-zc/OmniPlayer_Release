package com.omniplayer.movie

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.movie.MovieCatalog
import com.omniplayer.movie.MovieSources
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MovieSourcesOnlineAcceptanceTest {
    @Test fun searchesAndResolvesAnEpisodeFromEveryBundledSource() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("movieSourcesOnlineAcceptance") == "true")
        val appContext = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sources = MovieSources.presets(appContext).associateBy { it.id }
        val requested = InstrumentationRegistry.getArguments().getString("movieSourcesOnlineSource").orEmpty()
        val cases = requested.split(",").filter(String::isNotBlank).ifEmpty { sources.keys.toList() }
        val queries = InstrumentationRegistry.getArguments().getString("movieSourcesOnlineQueries")
            .orEmpty().split(',').filter(String::isNotBlank)
            .ifEmpty { listOf("\u8718\u86db\u4fa0", "\u54ea\u5412", "\u5e86\u4f59\u5e74") }
        val failures = mutableListOf<String>()
        for (id in cases) {
            val source = sources[id]
            if (source == null) {
                failures += "$id: preset missing"
                continue
            }
            val attempts = mutableListOf<String>()
            val samples = mutableListOf<String>()
            var selectedQuery = ""
            var resolvedCandidate: Pair<MovieItem, Pair<Pair<String, String>, MovieMedia>>? = null
            for (query in queries) {
                val matches = runCatching { MovieCatalog.fetch(source, query, appContext) }
                    .onFailure { attempts += "$query search: ${it.javaClass.simpleName}: ${it.message}" }
                    .getOrDefault(emptyList())
                    .filter { it.title.contains(query, ignoreCase = true) }
                samples += matches.take(4).map { "$query: ${it.title} [${it.provider?.name}]" }
                val playable = matches.take(12).firstNotNullOfOrNull { movie ->
                    runCatching {
                        val detail = MovieCatalog.details(movie, appContext)
                        val episode = MovieCatalog.episodes(detail).firstOrNull()
                        if (episode == null) {
                            attempts += "$query / ${movie.title} [${movie.provider?.api}]: detail lines=${detail.playFrom}; urls=${detail.playUrls.take(1)}"
                            null
                        } else {
                            val media = runCatching { MovieCatalog.resolveEpisode(detail, episode.first, episode.second.substringAfter('|'), appContext) }
                                .onFailure { attempts += "$query / ${movie.title} [${movie.provider?.api}]: resolve failed: ${it.message}" }
                                .getOrNull()
                            if (media != null && media.url.startsWith("http", true)) movie to (episode to media)
                            else {
                                attempts += "$query / ${movie.title} [${movie.provider?.api}] ext=${movie.provider?.extension}: resolved non-HTTP media ${media?.url}"
                                null
                            }
                        }
                    }.onFailure { attempts += "$query / ${movie.title} [${movie.provider?.api}]: detail failed: ${it.stackTraceToString().lineSequence().take(6).joinToString(" | ")}" }.getOrNull()
                }
                if (playable != null) {
                    selectedQuery = query
                    resolvedCandidate = playable
                    break
                }
            }
            if (resolvedCandidate == null) {
                val scanned = runCatching { MovieCatalog.providers(source) }
                val providers = scanned.getOrNull()?.take(24)?.joinToString { "${it.name}:${it.api}" } ?: "provider scan failed: ${scanned.exceptionOrNull()?.message}"
                val scriptDiagnostics = scanned.getOrNull().orEmpty().filter { it.type == 3 && it.api.substringBefore('?').endsWith(".js", true) }
                    .take(4).joinToString { provider ->
                        val result = runCatching { MovieCatalog.searchProvider(provider, queries.first(), appContext) }
                        "${provider.name}: ${result.getOrNull()?.size ?: result.exceptionOrNull()?.message}"
                    }
                failures += "$id: no searchable playable episode (queries=$queries; samples=${samples.take(12)}; attempts=${attempts.take(12)}; scripts=$scriptDiagnostics; providers=$providers)"
            } else {
                val (movie, episodeAndMedia) = resolvedCandidate!!
                android.util.Log.i(
                    "MovieSourceAcceptance",
                    "$id PASS query=$selectedQuery provider=${movie.provider?.name} title=${movie.title} episode=${episodeAndMedia.first.second.substringBefore('|')} media=${episodeAndMedia.second.url}"
                )
            }
        }
        assertTrue("Live movie sources failed: ${failures.joinToString("; ")}", failures.isEmpty())
    }
}
