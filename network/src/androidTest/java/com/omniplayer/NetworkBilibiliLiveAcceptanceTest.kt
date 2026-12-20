package com.omniplayer

import android.content.Intent
import android.view.TextureView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkCatalog
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.NetworkSites
import com.omniplayer.network.model.NetworkEpisode
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real-site acceptance: every public episode must map to and render its own Bilibili media. */
@RunWith(AndroidJUnit4::class)
class NetworkBilibiliLiveAcceptanceTest {
    @Test fun everyPublicShowboyEpisodeMapsToItsOwnPlayableMedia() {
        assumeTrue("Bilibili API is unreachable from this test network", canReachBilibili())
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
            "Bilibili season must expose all 40 episodes; searchCounts=${matching.map { it.episodeCount }}; " +
                "detailCounts=${inspected.map { (candidate, detail) -> candidate.url to detail.episodes.size }}",
            complete != null
        )

        val (series, detail) = complete!!
        val episodes = detail.episodes
        assertTrue("The selected Bilibili series title must identify the requested show", series.title.contains(query))
        assertEquals("Every episode must have a title", episodes.size, episodes.count { it.title.isNotBlank() })
        assertTrue("Every episode page must be an official HTTPS Bilibili URL", episodes.all {
            it.pageUrl.startsWith("https://") && URL(it.pageUrl).host.endsWith("bilibili.com")
        })
        assertEquals("Episode page URLs must be unique", episodes.size, episodes.map { it.pageUrl }.distinct().size)
        assertEquals("Episode identity keys must be unique", episodes.size, episodes.map { it.id }.distinct().size)

        val numberedEpisodes = episodes.mapNotNull { episode ->
            val number = episode.title.trim().toIntOrNull() ?: run {
                val match = Regex("(?:\\u7b2c\\s*)?(\\d{1,3})\\s*(?:\\u96c6|\\u671f|\\u8bdd)|episode\\s*(\\d{1,3})", RegexOption.IGNORE_CASE)
                    .find(episode.title) ?: return@mapNotNull null
                match.groupValues[1].ifBlank { match.groupValues[2] }.toIntOrNull()
            }
            number?.let { it to episode }
        }.groupBy({ it.first }, { it.second })
        for (number in 1..40) {
            val matches = numberedEpisodes[number].orEmpty()
            assertEquals("Episode $number must have exactly one independent entry; titles=${episodes.map { it.title }}", 1, matches.size)
            assertTrue("Episode $number must retain its own episode identity", matches.single().id.isNotBlank())
        }

        val publicEpisodes = episodes.filterNot { it.vipRequired }
        assertFalse("The public season must expose at least one non-VIP episode", publicEpisodes.isEmpty())
        val resolved = publicEpisodes.map { episode ->
            val media = NetworkCatalog.resolveEpisodeMedia(site, episode)
            assertTrue("Non-VIP episode '${episode.title}' (${episode.pageUrl}) must resolve HTTPS media", media.startsWith("https://"))
            assertTrue("Non-VIP episode '${episode.title}' must resolve a direct media stream", isDirectMedia(media))
            episode to media
        }

        assertEquals("Every public episode must resolve to a distinct episode media target", resolved.size, resolved.map { it.second }.distinct().size)
        resolved.forEach { (episode, mediaUrl) -> assertBuiltInPlayback(episode, mediaUrl, episodes) }
    }

    private fun isDirectMedia(value: String): Boolean =
        listOf(".m3u8", ".mpd", ".mp4", ".m4v", ".flv", ".webm", ".mov", ".avi", ".mkv")
            .any { value.contains(it, ignoreCase = true) }

    private fun assertBuiltInPlayback(episode: NetworkEpisode, mediaUrl: String, allEpisodes: List<NetworkEpisode>) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val episodesPayload = org.json.JSONArray().apply {
            allEpisodes.forEach { item ->
                put(org.json.JSONObject().put("id", item.id).put("title", item.title)
                    .put("url", item.pageUrl).put("vipRequired", item.vipRequired))
            }
        }.toString()
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, mediaUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, episode.title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, "Bilibili")
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "bilibili")
            .putExtra(NetworkPlayerActivity.EXTRA_EPISODES, episodesPayload)
            .putExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
            .putExtra(NetworkPlayerActivity.EXTRA_REFERER, episode.pageUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        assertEquals("The launch request must retain the selected Bilibili episode ID", episode.id,
            intent.getStringExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID))
        assertEquals("The launch request must retain the selected official episode page", episode.pageUrl,
            intent.getStringExtra(NetworkPlayerActivity.EXTRA_REFERER))
        assertEquals("The player must receive every episode entry", allEpisodes.size,
            org.json.JSONArray(intent.getStringExtra(NetworkPlayerActivity.EXTRA_EPISODES)).length())

        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        val renderedFrames = AtomicInteger(0)
        val failure = AtomicReference("")
        try {
            scenario.onActivity { activity ->
                val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                val player = field.get(activity) as ExoPlayer
                player.volume = 0f
                player.addAnalyticsListener(object : AnalyticsListener {
                    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                        renderedFrames.incrementAndGet()
                    }
                })
                player.addListener(object : Player.Listener {
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        failure.set(error.message.orEmpty())
                    }
                })
                player.setMediaItem(MediaItem.fromUri(mediaUrl))
                player.prepare()
                player.play()
            }
            val deadline = System.currentTimeMillis() + 45_000L
            while (System.currentTimeMillis() < deadline && renderedFrames.get() == 0 && failure.get().isBlank()) Thread.sleep(250L)
            assertTrue("Built-in player failed to render '${episode.title}' from ${episode.pageUrl}; media=${safeMediaLabel(mediaUrl)}; error=${safeDiagnostic(failure.get())}", renderedFrames.get() > 0)
            val playbackDeadline = System.currentTimeMillis() + 8_000L
            var position = 0L
            while (System.currentTimeMillis() < playbackDeadline && position < 1_000L && failure.get().isBlank()) {
                scenario.onActivity { activity ->
                    val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                    position = (field.get(activity) as ExoPlayer).currentPosition
                }
                if (position < 1_000L) Thread.sleep(200L)
            }
            assertTrue("'${episode.title}' rendered a frame but did not advance playback; error=${failure.get()}", position >= 1_000L)
            scenario.onActivity { activity ->
                val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                val player = field.get(activity) as ExoPlayer
                assertTrue("The player must load the resolved media target for '${episode.title}' (${safeMediaLabel(mediaUrl)})",
                    mediaUrl == player.currentMediaItem?.localConfiguration?.uri?.toString())
                assertTrue("Video dimensions are missing for '${episode.title}': ${player.videoSize}", player.videoSize.width > 0 && player.videoSize.height > 0)
                val playerView = activity.findViewById<PlayerView>(com.omniplayer.network.R.id.network_player_surface)
                assertTrue("Playback must use the in-app rotation-aware TextureView", playerView?.videoSurfaceView is TextureView)
                assertTrue("Bilibili video frame must be rotated upright", playerView?.videoSurfaceView?.rotation == 180f)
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

    private fun safeMediaLabel(raw: String): String = runCatching {
        val uri = java.net.URI(raw)
        val extension = uri.path.orEmpty().substringAfterLast('.', "stream").take(8)
        "${uri.host.orEmpty()}/?.$extension"
    }.getOrDefault("media stream")

    private fun safeDiagnostic(message: String): String = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
        .replace(message) { safeMediaLabel(it.value.substringBefore('?')) }
}
