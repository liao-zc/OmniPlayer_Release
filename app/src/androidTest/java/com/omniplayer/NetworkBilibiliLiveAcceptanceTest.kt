package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import com.omniplayer.network.NetworkCatalog
import com.omniplayer.network.model.NetworkEpisode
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
                "detailCounts=${inspected.map { (candidate, detail) -> candidate.url to detail.episodes.size }}; " +
                "viewShapes=${matching.take(2).map { candidate -> describeViewShape(candidate.url) }}",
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
        val explicitlySelectedEpisode = resolved.getOrNull(1) ?: resolved.first()
        assertBuiltInPlayback(explicitlySelectedEpisode.first, explicitlySelectedEpisode.second, episodes)
    }

    private fun describeViewShape(videoUrl: String): String {
        val bvid = Regex("BV[0-9A-Za-z]+").find(videoUrl)?.value
        val aid = Regex("(?:av|aid=)(\\d+)", RegexOption.IGNORE_CASE).find(videoUrl)?.groupValues?.getOrNull(1)
        val probes = buildList {
            if (bvid != null) add("https://api.bilibili.com/x/web-interface/view?bvid=$bvid")
            if (aid != null) {
                add("https://api.bilibili.com/x/web-interface/view?aid=$aid")
                add("https://api.bilibili.com/x/web-interface/view/detail?aid=$aid")
                add("https://app.bilibili.com/x/v2/view?aid=$aid&mobi_app=android&build=1002000&platform=android")
                add("https://m.bilibili.com/video/av$aid/")
            }
        }
        return probes.joinToString(" | ") { probeEndpoint(it) }
    }

    private fun probeEndpoint(endpoint: String): String {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
            connection.setRequestProperty("Referer", "https://www.bilibili.com/")
            connection.setRequestProperty("Origin", "https://www.bilibili.com")
            connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val payload = runCatching { org.json.JSONObject(body) }.getOrNull()
            val data = payload?.optJSONObject("data")
            val season = data?.optJSONObject("ugc_season")
            val sections = season?.optJSONArray("sections")
            val firstSection = sections?.optJSONObject(0)
            val episodeRows = firstSection?.optJSONArray("episodes")
            "${endpoint.substringAfter("bilibili.com")}:http=$responseCode,api=${payload?.optInt("code", -1)}," +
                "data=${data?.names()},season=${season?.names()},sections=${sections?.length()}," +
                "episodes=${episodeRows?.length()},body=${body.take(350)}"
        } catch (error: Exception) {
            "${endpoint.substringAfter("bilibili.com")}:${error.javaClass.simpleName}:${error.message}"
        } finally {
            connection.disconnect()
        }
    }

    private fun org.json.JSONObject.names(): String = keys().asSequence().toList().sorted().joinToString(",")

    private fun assertBuiltInPlayback(episode: NetworkEpisode, mediaUrl: String, allEpisodes: List<NetworkEpisode>) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val episodesPayload = org.json.JSONArray().apply { allEpisodes.forEach { item ->
            put(org.json.JSONObject().put("id", item.id).put("title", item.title).put("url", item.pageUrl).put("vipRequired", item.vipRequired))
        } }.toString()
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, mediaUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, episode.title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, "Bilibili")
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "bilibili")
            .putExtra(NetworkPlayerActivity.EXTRA_EPISODES, episodesPayload)
            .putExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
            .putExtra(NetworkPlayerActivity.EXTRA_REFERER, episode.pageUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        val frame = java.util.concurrent.atomic.AtomicBoolean(false)
        val failure = java.util.concurrent.atomic.AtomicReference("")
        try {
            assertTrue("The requested non-first episode is selected directly", intent.getStringExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID) == episode.id)
            assertTrue("The player receives the complete episode list", org.json.JSONArray(intent.getStringExtra(NetworkPlayerActivity.EXTRA_EPISODES)).length() == allEpisodes.size)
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
}
