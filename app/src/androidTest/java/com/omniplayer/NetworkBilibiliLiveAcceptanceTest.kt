package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkCatalog
import com.omniplayer.network.NetworkSites
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real-site acceptance for the Bilibili season whose search card currently exposes only a short preview. */
@RunWith(AndroidJUnit4::class)
class NetworkBilibiliLiveAcceptanceTest {
    @Test fun showboySearchHydratesAtLeastFortyUniqueEpisodeLinks() {
        assumeTrue(
            "Bilibili API is unreachable from this test network; live acceptance remains unverified",
            canReachBilibili()
        )
        val site = NetworkSites.defaults.single { it.id == "bilibili" }
        val query = "\u5c11\u5e74\u5305\u9752\u5929"
        val search = NetworkCatalog.fetch(site, site.searchUrl(query))
        val matching = search.filter {
            it.title.filterNot(Char::isWhitespace).contains(query) &&
                (it.episodeCollectionId.isNotBlank() || it.url.contains("/video/BV", true) || it.url.contains("/bangumi/play/", true))
        }.sortedByDescending { it.episodeCount }
        assertTrue("Bilibili returned no matching series search card", matching.isNotEmpty())

        val complete = matching.asSequence().take(10).mapNotNull { candidate ->
            runCatching { candidate to NetworkCatalog.fetchDetail(site, candidate) }.getOrNull()
        }.firstOrNull { (_, detail) -> detail.episodes.size >= 40 }
        assertTrue("少年包青天 must expose at least 40 episodes; counts=${matching.map { it.episodeCount }}", complete != null)
        val episodes = complete!!.second.episodes
        assertTrue("Each episode must have a title", episodes.all { it.title.isNotBlank() })
        assertTrue("Each episode must retain a usable HTTPS URL", episodes.all { it.pageUrl.startsWith("https://") })
        assertTrue("Episode URLs must not repeat", episodes.map { it.pageUrl }.distinct().size == episodes.size)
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
