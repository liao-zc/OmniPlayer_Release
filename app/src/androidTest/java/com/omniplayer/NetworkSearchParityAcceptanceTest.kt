package com.omniplayer

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.network.model.NetworkDetail
import com.omniplayer.network.model.NetworkVideo
import com.omniplayer.network.model.NetworkSite
import com.omniplayer.network.model.*
import com.omniplayer.network.NetworkSearchAcceptance
import com.omniplayer.network.NetworkCatalog
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.NetworkSites
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 5 official search backends x 3 requested phrases x 3 independent acceptance checks = 45 checks. */
@RunWith(AndroidJUnit4::class)
class NetworkSearchParityAcceptanceTest {
    private val queries = listOf("\u5c11\u5e74\u5305\u9752\u5929", "\u6211\u662f\u6b4c\u624b", "\u4e2d\u56fd\u597d\u58f0\u97f3")

    @Test fun all45SiteQueryResultDetailAndEpisodeChecksPassAgainstOfficialSearchData() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Local CI forwards this port with `adb reverse` when the AVD has no external NAT route.
        InstrumentationRegistry.getArguments().getString("networkProxyPort")?.toIntOrNull()?.let { port ->
            System.setProperty("http.proxyHost", "127.0.0.1")
            System.setProperty("http.proxyPort", port.toString())
            System.setProperty("https.proxyHost", "127.0.0.1")
            System.setProperty("https.proxyPort", port.toString())
            System.setProperty("omni.search.testProxyPort", port.toString())
        }
        val context = instrumentation.targetContext
        var activity: NetworkHomeActivity? = null
        val scenario = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        try {
            scenario.onActivity { activity = it }
            val sites = NetworkSites.defaults
            assertTrue("The presets are Youku, iQIYI, Tencent Video, Mango TV and bilibili", sites.map { it.id }.toSet() == setOf("youku", "iqiyi", "tencent", "mango", "bilibili"))
            var completed = 0
            val pairFailures = mutableListOf<String>()
            val playbackFailures = mutableListOf<String>()
            val completeEpisodeLists = mutableListOf<Triple<com.omniplayer.network.model.NetworkSite, com.omniplayer.network.model.NetworkVideo, NetworkDetail>>()
            sites.forEach { site ->
                queries.forEach { query ->
                    val searchUrl = site.searchUrl(query)
                    val result = NetworkSearchAcceptance.fetch(activity!!, site, searchUrl)
                    android.util.Log.i("NetworkParityRows", "${site.id}|$query|${result.take(15).map { it.title + "#" + it.episodeCount + "/" + it.episodes.size }}")

                    assertTrue("${site.name} / $query: website-backed search returned results", result.isNotEmpty())
                    assertTrue("${site.name} / $query: every result maps to a configured source site", result.all { item -> sites.any { it.id == item.siteId } })
                    assertTrue("${site.name} / $query: every displayed result has a title and HTTPS detail URL", result.all { it.title.isNotBlank() && it.url.startsWith("https://") })
                    assertTrue("${site.name} / $query: duplicate result URLs are removed", result.map { it.url }.distinct().size == result.size)
                    completed++

                    val normalizedQuery = query.filterNot(Char::isWhitespace)
                    val relevant = result.filter { it.title.filterNot(Char::isWhitespace).contains(normalizedQuery) }
                    assertTrue("${site.name} / $query: native result titles retain the searched phrase; got=${result.map { it.title }}", relevant.isNotEmpty())
                    assertTrue("${site.name} / $query: each search card maps to an HTTPS detail URL with a title", result.all { it.title.isNotBlank() && it.url.startsWith("https://") })
                    completed++

                    val candidates = relevant.sortedWith(compareByDescending<com.omniplayer.network.model.NetworkVideo> { it.episodes.size }.thenByDescending { it.episodeCount })
                    var verified: Pair<com.omniplayer.network.model.NetworkVideo, NetworkDetail>? = null
                    val incompleteSeries = mutableListOf<String>()
                    for (candidate in candidates) {
                        val provider = NetworkSites.defaults.firstOrNull { it.id == candidate.siteId } ?: site
                        val detail = runCatching { com.omniplayer.network.NetworkCatalog.fetchDetail(provider, candidate) }.getOrNull() ?: continue
                        android.util.Log.i("NetworkEpisodeProbe", "${site.id}|$query|${candidate.title}|declared=${candidate.episodeCount}|collected=${detail.episodes.size}|url=${candidate.url}")
                        val countMatches = candidate.episodeCount == 0 || detail.episodes.size >= candidate.episodeCount
                        val validEpisodes = detail.episodes.isNotEmpty() && detail.episodes.all {
                            it.title.isNotBlank() && it.pageUrl.startsWith("https://")
                        }
                        if (candidate.episodeCount > 0 && (!countMatches || !validEpisodes)) {
                            incompleteSeries += "${candidate.title}: extracted ${detail.episodes.size}/${candidate.episodeCount}"
                        }
                        if (detail.video.siteId == candidate.siteId.ifBlank { site.id } && detail.video.title.isNotBlank() &&
                            detail.video.url == candidate.url && countMatches && validEpisodes &&
                            (candidate.episodeCount > 0 || detail.episodes.isNotEmpty())) {
                            verified = candidate to detail
                            break
                        }
                    }
                    // A one-off result with no declared episode count must not hide
                    // an incomplete series returned for this same search phrase.
                    val match = verified?.takeUnless { pair ->
                        pair.first.episodeCount == 0 && incompleteSeries.isNotEmpty()
                    }
                    if (match == null) {
                        pairFailures += "${site.name} / $query: no matching complete episode list; ${incompleteSeries.joinToString("; ").ifBlank { "no complete series result" }}; titles=${relevant.map { it.title }}"
                        completed++
                        return@forEach
                    }
                    val (show, detail) = match
                    android.util.Log.i("NetworkParity", "${site.id}|$query|${show.title}|episodes=${detail.episodes.size}|declared=${show.episodeCount}")
                    detail.episodes.forEach { episode ->
                        assertTrue("${site.name} / ${episode.title}: every episode must return a usable HTTPS episode link", episode.pageUrl.startsWith("https://"))
                    }
                    completeEpisodeLists += Triple(site, show, detail)
                    completed++
                }
            }
            assertTrue("All 45 website search/result/detail/episode checks ran", completed == 45)
            // Complete extraction and link assertions for all 15 site/query pairs before
            // testing media. This keeps a playback limitation from hiding a link defect.
            completeEpisodeLists.forEach { (site, _, detail) -> detail.episodes.forEach { episode ->
                if (episode.vipRequired || com.omniplayer.network.NetworkCatalog.isVipRequired(episode.title + " " + episode.pageUrl)) {
                    assertVipMemberHandling(episode)
                } else {
                    runCatching { assertBuiltInPlayback(instrumentation, context, site, episode) }
                        .onFailure { playbackFailures += "${site.name} / ${episode.title}: ${it.message.orEmpty()}" }
                }
            } }
            assertTrue(
                "All 15 provider/query pairs must expose complete lists and every non-VIP episode must play. " +
                    "Incomplete lists: ${pairFailures.joinToString(" | ")}; playback failures: ${playbackFailures.joinToString(" | ")}",
                pairFailures.isEmpty() && playbackFailures.isEmpty()
            )
        } finally {
            scenario.close()
        }
    }

    private fun assertVipMemberHandling(episode: NetworkEpisode) {
        assertTrue("VIP episodes remain linked in the native episode list", episode.pageUrl.startsWith("https://"))
        assertTrue("VIP flag or provider marker must be detectable for member prompt", episode.vipRequired ||
            com.omniplayer.network.NetworkCatalog.isVipRequired(episode.title + " " + episode.pageUrl))
    }

    private fun assertBuiltInPlayback(
        instrumentation: android.app.Instrumentation,
        context: android.content.Context,
        site: com.omniplayer.network.model.NetworkSite,
        episode: NetworkEpisode
    ) {
        val mediaUrl = NetworkCatalog.resolveEpisodeMedia(site, episode)
        assertTrue("${site.name} / ${episode.title}: no public media URL for the in-app player", mediaUrl.isNotBlank())
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, mediaUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, episode.title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, site.name)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, site.id)
            .putExtra(NetworkPlayerActivity.EXTRA_REFERER, episode.pageUrl)
            .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
        val scenario = ActivityScenario.launch<NetworkPlayerActivity>(intent)
        val firstFrame = AtomicBoolean(false)
        val playbackFailed = AtomicBoolean(false)
        val position = AtomicLong(0L)
        val playbackError = java.util.concurrent.atomic.AtomicReference("")
        try {
            scenario.onActivity { activity ->
                val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                val player = field.get(activity) as ExoPlayer
                player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onRenderedFirstFrame(
                        eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                        output: Any,
                        renderTimeMs: Long
                    ) { firstFrame.set(true) }
                })
                player.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) { position.set(player.currentPosition) }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        playbackError.set(error.message.orEmpty())
                        playbackFailed.set(true)
                    }
                })
                player.play()
            }
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline && !playbackFailed.get() && (!firstFrame.get() || position.get() < 500L)) {
                Thread.sleep(200)
                scenario.onActivity { activity ->
                    val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                    position.set((field.get(activity) as ExoPlayer).currentPosition)
                }
            }
            assertTrue("${site.name} / ${episode.title}: built-in player did not render a video frame; error=${playbackError.get()}", firstFrame.get())
            assertTrue("${site.name} / ${episode.title}: built-in player position did not advance", position.get() >= 500L)
        } finally {
            scenario.close()
        }
    }
}
