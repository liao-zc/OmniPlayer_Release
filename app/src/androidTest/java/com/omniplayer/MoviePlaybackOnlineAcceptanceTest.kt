package com.omniplayer

import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.core.media.PlaybackGatewayRegistry
import com.omniplayer.core.media.PlaybackRequest
import com.omniplayer.movie.MovieCatalog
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
        val source = MovieSources.defaults.first { it.id == "dongli" }
        val matches = MovieCatalog.fetch(source, "蜘蛛侠").filter { it.title.contains("蜘蛛侠") }
        val media = matches.asSequence()
            .mapNotNull { runCatching { MovieCatalog.details(it) }.getOrNull() }
            .flatMap { MovieCatalog.episodes(it).asSequence() }
            .map { it.second.substringAfter('|') }
            .firstOrNull { url ->
                val path = url.substringBefore('?').lowercase()
                (path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".mpd")) &&
                    (url.startsWith("http://") || url.startsWith("https://"))
            }
        requireNotNull(media) { "No direct Spider-Man media URL found in ${source.name}" }

        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertTrue("App host did not register its existing player", PlaybackGatewayRegistry.play(
            context,
            PlaybackRequest(media, "蜘蛛侠", "蜘蛛侠", source.name, "movie-cms")
        ))

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var activity: NetworkPlayerActivity? = null
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline && activity == null) {
            instrumentation.runOnMainSync {
                activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<NetworkPlayerActivity>().firstOrNull()
            }
            Thread.sleep(150)
        }
        requireNotNull(activity) { "Movie playback did not open the existing network player" }
        val playerField = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
        val player = playerField.get(activity) as ExoPlayer
        val frameDeadline = System.currentTimeMillis() + 45_000
        var rendered = false
        while (System.currentTimeMillis() < frameDeadline) {
            instrumentation.runOnMainSync {
                rendered = player.videoSize.width > 0 && player.videoSize.height > 0 &&
                    player.isPlaying && player.currentPosition > 1_000
            }
            if (rendered) break
            Thread.sleep(300)
        }
        assertTrue("Spider-Man stream did not render a frame and advance in the host player", rendered)
    }
}
