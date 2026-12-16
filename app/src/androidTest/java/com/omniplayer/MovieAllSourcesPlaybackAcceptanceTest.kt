package com.omniplayer

import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.media.PlaybackGatewayRegistry
import com.omniplayer.core.media.PlaybackRequest
import com.omniplayer.movie.MovieCatalog
import com.omniplayer.movie.MovieLibrary
import com.omniplayer.movie.MovieRecord
import com.omniplayer.movie.MovieSources
import com.omniplayer.movie.runtime.MovieExtensionRuntime
import com.omniplayer.network.NetworkPlayerActivity
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MovieDefaultSourcePlaybackAcceptanceTest {
    @Test fun searchesAndRendersAFrameForDefaultBundledSources() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("moviePlaybackAcceptance") == "true")
        val appContext = ApplicationProvider.getApplicationContext<android.content.Context>()
        val activityScenario = ActivityScenario.launch(com.omniplayer.movie.MovieHomeActivity::class.java)
        var movieHome: com.omniplayer.movie.MovieHomeActivity? = null
        activityScenario.onActivity { movieHome = it }
        val hostContext = checkNotNull(movieHome) { "Movie home activity did not start" }
        val allSources = MovieSources.presets(appContext).associateBy { it.id }
        val requestedIds = InstrumentationRegistry.getArguments().getString("movieSourceIds").orEmpty()
            .split(',').filter(String::isNotBlank)
        val sources = if (requestedIds.isEmpty()) {
            allSources.values.filter { it.defaultSelected }
        } else {
            requestedIds.mapNotNull(allSources::get)
        }
        val queries = InstrumentationRegistry.getArguments().getString("moviePlaybackQueries")
            .orEmpty().split(',').filter(String::isNotBlank)
            .ifEmpty { listOf("\u8718\u86db\u4fa0", "\u54ea\u5412", "\u5e86\u4f59\u5e74") }
        val candidateLimit = InstrumentationRegistry.getArguments().getString("moviePlaybackCandidateLimit")
            ?.toIntOrNull()?.coerceIn(1, 72) ?: 8
        val episodeLimit = InstrumentationRegistry.getArguments().getString("moviePlaybackEpisodeLimit")
            ?.toIntOrNull()?.coerceIn(1, 3) ?: 3
        check(sources.isNotEmpty()) { "No default movie source selected for playback acceptance" }

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val diagnosticProviderKey = InstrumentationRegistry.getArguments().getString("movieDiagnosticProviderKey").orEmpty()
        val previousHistory = MovieLibrary.history(appContext)
        val failures = mutableListOf<String>()
        try {
            for (source in sources) {
                var renderedIdentity = ""
                val diagnostics = mutableListOf<String>()
                var sourceAccepted = false
                val discoveredProviders = runCatching { MovieCatalog.providers(source) }.getOrDefault(emptyList())
                android.util.Log.i(
                    "MoviePlaybackAcceptance",
                    "${source.id} providers=${discoveredProviders.size} " +
                        discoveredProviders.take(8).joinToString { "${it.key}:${it.name}:${it.api}:${it.javaExtensionJar}" }
                )
                if (diagnosticProviderKey.isNotBlank()) {
                    val provider = discoveredProviders.singleOrNull { it.key == diagnosticProviderKey }
                        ?: error("${source.id} has no provider $diagnosticProviderKey")
                    for (query in queries) {
                        if (provider.api.startsWith("csp_")) {
                            val raw = MovieExtensionRuntime.search(hostContext, provider.extensionProvider(), query)
                            android.util.Log.i(
                                "MoviePlaybackAcceptance",
                                "${source.id} provider=${provider.key} raw-length=${raw.length} raw=${raw.take(1200)}"
                            )
                        }
                        val rows = MovieCatalog.searchProvider(provider, query, hostContext)
                        android.util.Log.i(
                            "MoviePlaybackAcceptance",
                            "${source.id} provider=${provider.key} raw-search rows=${rows.size} " +
                                rows.take(5).joinToString { it.title }
                        )
                    }
                    continue
                }
                for (query in queries) {
                    val fetched = runCatching { MovieCatalog.fetch(source, query, hostContext) }
                        .onFailure { diagnostics += "$query search: ${it.javaClass.simpleName}: ${it.message}" }
                        .getOrDefault(emptyList())
                    android.util.Log.i(
                        "MoviePlaybackAcceptance",
                        "${source.id} query=$query rows=${fetched.size} " +
                            fetched.take(5).joinToString {
                                "${it.title}[${it.provider?.key ?: it.sourceName};${it.provider?.api};${it.provider?.type};${it.provider?.javaExtensionJar}]"
                            }
                    )
                    val results = fetched.filter { it.title.contains(query, ignoreCase = true) }
                    android.util.Log.i(
                        "MoviePlaybackAcceptance",
                        "${source.id} matchingProviders=" + results.groupingBy { it.provider?.key ?: it.sourceName }.eachCount()
                    )
                    if (results.isEmpty()) {
                        diagnostics += "$query search: ${fetched.size} rows, no title match; sample=${fetched.take(5).joinToString { it.title }}"
                    }
                    val candidates = results.take(candidateLimit).asSequence().flatMap { result ->
                        runCatching {
                            android.util.Log.i(
                                "MoviePlaybackAcceptance",
                                "${source.id} detail=${result.title} provider=${result.provider?.key}"
                            )
                            val detail = MovieCatalog.details(result, hostContext)
                            val episodes = MovieCatalog.episodes(detail).take(episodeLimit)
                            android.util.Log.i(
                                "MoviePlaybackAcceptance",
                                "${source.id} detail=${result.title} episodes=${episodes.size}"
                            )
                            if (episodes.isEmpty() && InstrumentationRegistry.getArguments().getString("movieDiagnoseDetails") == "true") {
                                result.provider?.takeIf { it.api.startsWith("csp_") || it.javaExtensionJar.isNotBlank() }?.let { provider ->
                                    val raw = MovieExtensionRuntime.detail(hostContext, provider.extensionProvider(), result.id)
                                    android.util.Log.i("MoviePlaybackAcceptance", "${source.id} detailShape=${jsonShape(raw)}")
                                }
                            }
                            if (episodes.isEmpty()) diagnostics += "$query / ${result.title}: no episodes parsed from details"
                            episodes.map { episode -> Triple(detail, episode, result) }
                        }.onFailure { diagnostics += "$query / ${result.title} details: ${it.message}" }
                            .getOrDefault(emptyList()).asSequence()
                    }.mapNotNull { (detail, episode, result) ->
                        runCatching {
                            val media = MovieCatalog.resolveEpisode(detail, episode.first, episode.second.substringAfter('|'), hostContext)
                            if (media.url.startsWith("http://", true) || media.url.startsWith("https://", true)) {
                                android.util.Log.i("MoviePlaybackAcceptance", "${source.id} resolved=${result.title} ${media.url}")
                                Triple(result, episode, media)
                            } else {
                                diagnostics += "$query / ${result.title}: resolved non-HTTP media ${media.url}"
                                null
                            }
                        }.onFailure { diagnostics += "$query / ${result.title} / ${episode.second.substringBefore('|')} resolve: ${it.message}" }
                            .getOrNull()
                    }.distinctBy { it.third.url }.take(3).toList()

                    for ((movie, episode, media) in candidates) {
                        MovieLibrary.addHistory(
                            appContext,
                            MovieRecord(movie.id, movie.title, media.url, movie.sourceName, movie.poster, provider = movie.provider, headers = media.headers)
                        )
                        val opened = PlaybackGatewayRegistry.play(
                            hostContext,
                            PlaybackRequest(
                                media.url,
                                episode.second.substringBefore('|'),
                                movie.title,
                                movie.sourceName,
                                "movie-cms",
                                movie.poster,
                                media.headers
                            )
                        )
                        if (!opened) {
                            diagnostics += "$query / ${movie.title} / ${episode.second.substringBefore('|')}: shared player did not open"
                            continue
                        }

                        var activity: NetworkPlayerActivity? = null
                        val activityDeadline = System.currentTimeMillis() + 15_000
                        while (System.currentTimeMillis() < activityDeadline && activity == null) {
                            instrumentation.runOnMainSync {
                                activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                                    .filterIsInstance<NetworkPlayerActivity>().firstOrNull()
                            }
                            Thread.sleep(150)
                        }
                        if (activity == null) {
                            diagnostics += "$query / ${movie.title}: shared player activity did not start"
                            continue
                        }
                        val activeActivity = activity!!

                        val playerField = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                        val player = playerField.get(activeActivity) as ExoPlayer
                        var playback = ""
                        val frameDeadline = System.currentTimeMillis() + 30_000
                        while (System.currentTimeMillis() < frameDeadline) {
                            instrumentation.runOnMainSync {
                                playback = "state=${player.playbackState}, playing=${player.isPlaying}, position=${player.currentPosition}, " +
                                    "frame=${player.videoSize.width}x${player.videoSize.height}, " +
                                    "error=${player.playerError?.cause?.javaClass?.simpleName}:${player.playerError?.message}"
                                if (player.videoSize.width > 0 && player.videoSize.height > 0 && player.isPlaying && player.currentPosition > 1_000) {
                                    renderedIdentity = "$query | ${movie.provider?.name} | ${movie.title} | ${episode.second.substringBefore('|')} | ${media.url}"
                                }
                            }
                            if (renderedIdentity.isNotBlank()) break
                            Thread.sleep(300)
                        }
                        instrumentation.runOnMainSync { activeActivity.finish() }
                        if (renderedIdentity.isNotBlank()) {
                            sourceAccepted = true
                            break
                        }
                        diagnostics += "$query / ${movie.title} / ${episode.second.substringBefore('|')}: $playback; resolved=${media.url}"
                    }
                    if (sourceAccepted) break
                }

                if (sourceAccepted) {
                    android.util.Log.i("MoviePlaybackAcceptance", "${source.id} PASS $renderedIdentity")
                } else {
                    failures += "${source.id} (${source.url}): no episode rendered a frame; ${diagnostics.take(10).joinToString("; ")}"
                    android.util.Log.e("MoviePlaybackAcceptance", failures.last())
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<NetworkPlayerActivity>().forEach { it.finish() }
            }
            MovieLibrary.clear(appContext, MovieLibrary.HISTORY_KEY)
            previousHistory.asReversed().forEach { MovieLibrary.addHistory(appContext, it) }
            activityScenario.close()
        }

        assertTrue("Bundled movie sources failed in-app playback: ${failures.joinToString("\n")}", failures.isEmpty())
    }

    private fun jsonShape(raw: String): String {
        fun shape(value: Any?, depth: Int): String = when (value) {
            is JSONObject -> value.keys().asSequence().sorted().joinToString(prefix = "{", postfix = "}") { key ->
                val child = value.opt(key)
                val summary = if (depth >= 2 && child is String) "string(${child.length})"
                else if (depth >= 2) child?.javaClass?.simpleName ?: "null"
                else shape(child, depth + 1)
                "$key:$summary"
            }
            is JSONArray -> "array(${value.length()})" + value.opt(0)?.let { if (depth < 2) shape(it, depth + 1) else "" }.orEmpty()
            is String -> "string(${value.length})"
            null -> "null"
            else -> value.javaClass.simpleName
        }
        val parsed = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
        return shape(parsed, 0)
    }
}
