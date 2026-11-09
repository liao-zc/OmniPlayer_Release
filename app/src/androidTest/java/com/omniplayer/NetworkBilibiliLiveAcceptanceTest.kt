package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import com.omniplayer.network.NetworkCatalog
import com.omniplayer.network.NetworkEpisode
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.NetworkSites
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.PlayerView
import android.view.TextureView
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real-site acceptance for the Bilibili season whose search card currently exposes only a short preview. */
@RunWith(AndroidJUnit4::class)
class NetworkBilibiliLiveAcceptanceTest {
    @Test fun showboySearchHydratesAtLeastFortyUniqueEpisodeLinks() {
        assertTrue("Bilibili API is unreachable from this test network", canReachBilibili())
        val site = NetworkSites.defaults.single { it.id == "bilibili" }
        val query = "\u5c11\u5e74\u5305\u9752\u5929"
        val search = NetworkCatalog.fetch(site, site.searchUrl(query))
        val matching = search.filter {
            it.title.filterNot(Char::isWhitespace).contains(query) &&
                (it.episodeCollectionId.isNotBlank() || it.url.contains("/video/BV", true) ||
                    it.url.contains("/video/av", true) || it.url.contains("/bangumi/play/", true))
        }.sortedBy { kotlin.math.abs(it.episodeCount - 40) }
        assertTrue(
            "Bilibili returned no matching series search card; url=${site.searchUrl(query)}; " +
                "results=${search.take(20).map { listOf(it.title, it.url, it.episodeCount, it.episodeCollectionId) }}",
            matching.isNotEmpty()
        )

        val inspected = matching.take(10).mapNotNull { candidate ->
            runCatching { candidate to NetworkCatalog.fetchDetail(site, candidate) }.getOrNull()
        }
        val complete = inspected.firstOrNull { (_, detail) -> detail.episodes.size >= 40 }
        assertTrue(
            "Bilibili series must expose at least 40 episodes; searchCounts=${matching.map { it.episodeCount }}; " +
                "detailCounts=${inspected.map { (candidate, detail) -> candidate.url to detail.episodes.size }}",
            complete != null
        )
        val episodes = complete!!.second.episodes
        assertTrue("Each episode must have a title", episodes.all { it.title.isNotBlank() })
        assertTrue("Each episode must retain a usable HTTPS URL", episodes.all { it.pageUrl.startsWith("https://") })
        assertTrue("Episode URLs must not repeat", episodes.map { it.pageUrl }.distinct().size == episodes.size)

        val playableEpisodes = episodes.filterNot { it.vipRequired }
        assertTrue("The public season must expose at least one non-VIP episode", playableEpisodes.isNotEmpty())
        val resolved = playableEpisodes.map { episode ->
            val media = NetworkCatalog.resolveEpisodeMedia(site, episode)
            assertTrue("Non-VIP episode '${episode.title}' must resolve a public media URL in the app player", media.startsWith("https://"))
            episode to media
        }
        assertTrue("At least one non-VIP episode must be available to play", resolved.isNotEmpty())
        assertBuiltInPlayback(resolved.first().first, resolved.first().second)
    }

    private fun assertBuiltInPlayback(episode: NetworkEpisode, mediaUrl: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, mediaUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, episode.title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, "Bilibili")
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "bilibili")
            .putExtra(NetworkPlayerActivity.EXTRA_REFERER, episode.pageUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        val frame = java.util.concurrent.atomic.AtomicBoolean(false)
        val failure = java.util.concurrent.atomic.AtomicReference("")
        try {
            scenario.onActivity { activity ->
                val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                val player = field.get(activity) as ExoPlayer
                player.addAnalyticsListener(object : AnalyticsListener {
                    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                        frame.set(true)
                    }
                })
                player.addListener(object : Player.Listener {
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failure.set(error.message.orEmpty()) }
                })
                player.play()
            }
            val deadline = System.currentTimeMillis() + 30_000L
            while (System.currentTimeMillis() < deadline && !frame.get() && failure.get().isBlank()) Thread.sleep(250L)
            assertTrue("Built-in player did not render '${episode.title}'; error=${failure.get()}", frame.get())
            scenario.onActivity { activity ->
                val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                val player = field.get(activity) as ExoPlayer
                assertTrue("Bilibili video dimensions are missing: ${player.videoSize}", player.videoSize.width > 0 && player.videoSize.height > 0)
                val playerView = activity.findViewById<PlayerView>(com.omniplayer.network.R.id.network_player_surface)
                assertTrue("Bilibili playback must use the in-app rotation-aware TextureView", playerView?.videoSurfaceView is TextureView)
            }
        } finally {
            scenario.close()
        }
    }

    private fun canReachBilibili(): Boolean {
        val connection = URL("https://api.bilibili.com/x/web-interface/nav").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 4_000
            connection.readTimeout = 4_000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            connection.responseCode in 200..499
        } catch (_: Exception) {
            false
        } finally {
            connection.disconnect()
        }
    }
}
