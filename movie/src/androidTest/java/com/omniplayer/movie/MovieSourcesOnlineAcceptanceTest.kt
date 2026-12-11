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
    @Test fun searchSpiderManAcrossTwoSingleAndTwoMultiIndexes() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("movieSourcesOnlineAcceptance") == "true")
        val appContext = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sources = MovieSources.defaults.associateBy { it.id }
        val requested = InstrumentationRegistry.getArguments().getString("movieSourcesOnlineSource").orEmpty()
        val cases = requested.split(",").filter(String::isNotBlank).ifEmpty { listOf("dongli", "apple-cms", "xhztv-backup", "shiguang") }
        val failures = mutableListOf<String>()
        for (id in cases) {
            val source = sources[id]
            if (source == null) {
                failures += "$id: preset missing"
                continue
            }
            val matches = runCatching { MovieCatalog.fetch(source, "\u8718\u86db\u4fa0", appContext).filter { it.title.contains("\u8718\u86db\u4fa0") } }
                .onFailure { failures += "$id search: ${it.javaClass.simpleName}: ${it.message}" }
                .getOrDefault(emptyList())
            val attempts = mutableListOf<String>()
            val playable = matches.firstNotNullOfOrNull { movie ->
                runCatching {
                    val detail = MovieCatalog.details(movie, appContext)
                    val episode = MovieCatalog.episodes(detail).firstOrNull()
                    if (episode == null) {
                        attempts += "${movie.title} [${movie.provider?.api}]: detail lines=${detail.playFrom}; urls=${detail.playUrls.take(1)}"
                        null
                    } else {
                        val media = runCatching { MovieCatalog.resolveEpisode(detail, episode.first, episode.second.substringAfter('|'), appContext) }
                            .onFailure { attempts += "${movie.title} [${movie.provider?.api}]: resolve ${episode.second} failed: ${it.message}" }
                            .getOrNull()
                        if (media != null && media.url.startsWith("http", true)) movie to (episode to media)
                        else {
                            attempts += "${movie.title} [${movie.provider?.api}] ext=${movie.provider?.extension}: resolved non-HTTP media ${media?.url}"
                            null
                        }
                    }
                }.onFailure { attempts += "${movie.title} [${movie.provider?.api}]: detail failed: ${it.stackTraceToString().lineSequence().take(10).joinToString(" | ")}" }.getOrNull()
            }
            if (playable == null || !playable.second.second.url.startsWith("http", true)) {
                val samples = matches.take(6).joinToString { "${it.title} [${it.sourceName}]" }
                val scanned = runCatching { MovieCatalog.providers(source) }
                val providers = scanned.getOrNull()?.take(24)?.joinToString { "${it.name}:${it.api}" } ?: "provider scan failed: ${scanned.exceptionOrNull()?.message}"
                val scriptDiagnostics = scanned.getOrNull().orEmpty().filter { it.type == 3 && it.api.substringBefore('?').endsWith(".js", true) }
                    .take(4).joinToString { provider ->
                        val result = runCatching { MovieCatalog.searchProvider(provider, "\u8718\u86db\u4fa0", appContext) }
                        "${provider.name}: ${result.getOrNull()?.size ?: result.exceptionOrNull()?.message}"
                    }
                failures += "$id: no playable Spider-Man episode (matches=${matches.size}; candidate=${playable?.second?.second?.url}; samples=$samples; attempts=${attempts.take(12)}; scripts=$scriptDiagnostics; providers=$providers)"
            }
        }
        assertTrue("Live movie sources failed: ${failures.joinToString("; ")}", failures.isEmpty())
    }
}
