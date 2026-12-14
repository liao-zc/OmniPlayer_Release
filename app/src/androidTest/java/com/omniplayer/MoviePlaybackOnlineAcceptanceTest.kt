package com.omniplayer

import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.media.PlaybackGatewayRegistry
import com.omniplayer.core.media.PlaybackRequest
import com.omniplayer.movie.MovieCatalog
import com.omniplayer.movie.MovieLibrary
import com.omniplayer.movie.MovieRecord
import com.omniplayer.movie.MovieSources
import com.omniplayer.network.NetworkPlayerActivity
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MoviePlaybackOnlineAcceptanceTest {
    @Test fun spiderManEpisodeRendersAndAdvancesInHostPlayer() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("movieOnlineAcceptance") == "true")
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val source = MovieSources.presets(context).first { it.id == "dongli" }
        val keyword = "\u8718\u86db\u4fa0"
        val matches = MovieCatalog.fetch(source, keyword, context).filter { it.title.contains(keyword) }
        val candidates = matches.asSequence()
            .mapNotNull { runCatching { MovieCatalog.details(it, context) }.getOrNull() }
            .flatMap { movie -> MovieCatalog.episodes(movie).asSequence().map { movie to it } }
            .mapNotNull { (movie, episode) ->
                runCatching {
                    val media = MovieCatalog.resolveEpisode(movie, episode.first, episode.second.substringAfter('|'), context)
                    movie to (episode to media)
                }.getOrNull()
            }
            .filter { (_, pair) ->
                val url = pair.second.url
                val path = url.substringBefore('?').lowercase()
                (path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".mpd")) &&
                    (url.startsWith("http://") || url.startsWith("https://"))
            }
            .distinctBy { it.second.second.url }
            .take(10)
            .toList()
        require(candidates.isNotEmpty()) { "No direct Spider-Man media URLs found in ${source.name}" }

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val failures = mutableListOf<String>()
        val previousHistory = MovieLibrary.history(context)
        try {
            for ((movie, episodeAndMedia) in candidates) {
                val (episode, media) = episodeAndMedia
                val url = media.url
                MovieLibrary.addHistory(
                    context,
                    MovieRecord(movie.id, movie.title, url, movie.sourceName, movie.poster, provider = movie.provider, headers = media.headers)
                )
                val opened = PlaybackGatewayRegistry.play(
                    context,
                    PlaybackRequest(url, movie.title, movie.title, movie.sourceName, "movie-cms", headers = media.headers)
                )
                if (!opened) {
                    failures += "${android.net.Uri.parse(url).host}: host player unavailable"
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
                    failures += "${android.net.Uri.parse(url).host}: player activity did not open"
                    continue
                }
                val playerField = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                val player = playerField.get(activity) as ExoPlayer
                val frameDeadline = System.currentTimeMillis() + 15_000
                var rendered = false
                var playbackDiagnostics = ""
                while (System.currentTimeMillis() < frameDeadline) {
                    instrumentation.runOnMainSync {
                        rendered = player.videoSize.width > 0 && player.videoSize.height > 0 &&
                            player.isPlaying && player.currentPosition > 1_000
                        playbackDiagnostics = "host=${android.net.Uri.parse(url).host}, state=${player.playbackState}, " +
                            "playing=${player.isPlaying}, loading=${player.isLoading}, position=${player.currentPosition}, " +
                            "size=${player.videoSize.width}x${player.videoSize.height}, error=${player.playerError?.message}"
                    }
                    if (rendered) break
                    Thread.sleep(300)
                }
                if (rendered) {
                    val progressDeadline = System.currentTimeMillis() + 2_000
                    while (System.currentTimeMillis() < progressDeadline && MovieLibrary.history(context).firstOrNull { it.url == url }?.positionMs == 0L) {
                        Thread.sleep(100)
                    }
                    assertTrue("Host player persists movie playback progress", MovieLibrary.history(context).first { it.url == url }.positionMs > 0)
                    instrumentation.runOnMainSync { activity?.finish() }
                    return
                }
                failures += "$playbackDiagnostics, episode=${episode.second.substringBefore('|')}"
                instrumentation.runOnMainSync { activity?.finish() }
            }
            assertTrue("Spider-Man candidates did not render in the host player: ${failures.joinToString("; ")}", failures.isEmpty())
        } finally {
            instrumentation.runOnMainSync {
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<NetworkPlayerActivity>().forEach { it.finish() }
            }
            MovieLibrary.clear(context, MovieLibrary.HISTORY_KEY)
            previousHistory.asReversed().forEach { MovieLibrary.addHistory(context, it) }
        }
    }
}
