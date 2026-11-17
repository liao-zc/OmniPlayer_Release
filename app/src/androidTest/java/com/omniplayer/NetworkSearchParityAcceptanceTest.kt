package com.omniplayer

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkCatalog
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.network.NetworkMediaResolver
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.NetworkParseSources
import com.omniplayer.network.NetworkWebPlayerActivity
import com.omniplayer.network.NetworkSearchAcceptance
import com.omniplayer.network.NetworkSites
import com.omniplayer.network.ResolvedMedia
import com.omniplayer.network.model.NetworkDetail
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage

/** 5 official search backends x 3 requested phrases x 3 independent acceptance checks = 45 checks. */
@RunWith(AndroidJUnit4::class)
class NetworkSearchParityAcceptanceTest {
    private val queries = listOf("\u5c11\u5e74\u5305\u9752\u5929", "\u6211\u662f\u6b4c\u624b", "\u4e2d\u56fd\u597d\u58f0\u97f3")

    @Test fun all45SiteQueryChecksMatchOrExceedV0540() = runBlocking {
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
            val selectedSite = InstrumentationRegistry.getArguments().getString("networkSite").orEmpty()
            val selectedQueryKey = InstrumentationRegistry.getArguments().getString("networkQuery").orEmpty()
            val selectedQuery = mapOf(
                "boy-detective" to queries[0],
                "singer" to queries[1],
                "voice" to queries[2]
            )[selectedQueryKey].orEmpty()
            val testSites = sites.filter { selectedSite.isBlank() || it.id == selectedSite }
            val testQueries = queries.filter { selectedQuery.isBlank() || it == selectedQuery }
            assertTrue("Requested site must be one of the five presets", selectedSite.isBlank() || testSites.size == 1)
            assertTrue("Requested query must be boy-detective, singer, or voice", selectedQueryKey.isBlank() || testQueries.size == 1)
            var completed = 0
            val pairFailures = mutableListOf<String>()
            val playbackFailures = mutableListOf<String>()
            val completeEpisodeLists = mutableListOf<PlaybackCase>()
            testSites.forEach { site ->
                testQueries.forEach { query ->
                    val searchUrl = site.searchUrl(query)
                    val result = NetworkSearchAcceptance.fetch(activity!!, site, searchUrl)
                    android.util.Log.i("NetworkParityRows", "${site.id}|$query|${result.take(15).map { it.title + "#" + it.episodeCount + "/" + it.episodes.size }}")

                    val exactProviderResults = result.filter { it.siteId == site.id }
                    if (result.isEmpty()) pairFailures += "${site.name} / $query: official search returned no results"
                    if (exactProviderResults.isEmpty()) pairFailures += "${site.name} / $query: no results belong to the selected provider; returned=${result.map { it.siteId + ":" + it.url }}"
                    if (result.any { it.title.isBlank() || !it.url.startsWith("https://") }) pairFailures += "${site.name} / $query: result missing title or HTTPS detail URL"
                    if (result.map { it.url }.distinct().size != result.size) pairFailures += "${site.name} / $query: duplicate result URLs"
                    completed++

                    val normalizedQuery = query.filterNot(Char::isWhitespace)
                    val relevant = exactProviderResults.filter { it.title.filterNot(Char::isWhitespace).contains(normalizedQuery) }
                    if (relevant.isEmpty()) pairFailures += "${site.name} / $query: no selected-provider title retains the search phrase; titles=${exactProviderResults.map { it.title }}"
                    completed++

                    if (exactProviderResults.isEmpty()) {
                        pairFailures += "${site.name} / $query: no selected-provider detail page or episode list to validate"
                        completed++
                        return@forEach
                    }

                    val candidates = relevant.filterNot(::isAudioOnlyResult).sortedWith(
                        compareByDescending<com.omniplayer.network.model.NetworkVideo> { it.episodes.size }
                            .thenByDescending { it.episodeCount }
                    )
                    var verified: Pair<com.omniplayer.network.model.NetworkVideo, NetworkDetail>? = null
                    val incompleteSeries = mutableListOf<String>()
                    val accessRestrictedCandidates = mutableSetOf<String>()
                    // Keep each live provider/query run bounded even when search
                    // returns many matching seasons. Two candidates are enough to
                    // select the best complete series without crawling the full page.
                    for (candidate in candidates.take(MAX_DETAIL_CANDIDATES_PER_QUERY)) {
                        val provider = NetworkSites.defaults.firstOrNull { it.id == candidate.siteId } ?: site
                        val detail = runCatching { com.omniplayer.network.NetworkCatalog.fetchDetail(provider, candidate) }.getOrNull() ?: continue
                        android.util.Log.i("NetworkEpisodeProbe", "${site.id}|$query|${candidate.title}|declared=${candidate.episodeCount}|collected=${detail.episodes.size}|url=${candidate.url}")
                        if (detail.accessRestriction.isNotBlank()) {
                            accessRestrictedCandidates += candidate.id
                            android.util.Log.i("NetworkAccessRestriction", "${site.id}|$query|${candidate.title}|${detail.accessRestriction}")
                            continue
                        }
                        val validEpisodes = detail.episodes.isNotEmpty() && detail.episodes.all {
                            it.title.isNotBlank() && it.pageUrl.startsWith("https://") &&
                            NetworkCatalog.isOfficialSitePage(site, it.pageUrl)
                        }
                        val groupedEpisodeRows = if (site.id == "bilibili") detail.episodes.filter {
                            NetworkCatalog.isGroupedEpisodeLabel(it.title)
                        } else emptyList()
                        val claimedCount = Regex("(?:全|共)\\s*(\\d{1,3})\\s*(?:集|期)")
                            .find("${candidate.title} ${candidate.description}")?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        val expectedCount = maxOf(candidate.episodeCount, claimedCount)
                        val effectiveCountMatches = expectedCount == 0 || detail.episodes.size == expectedCount
                        if ((candidate.episodeCount > 0 || claimedCount > 0 || groupedEpisodeRows.isNotEmpty()) && (!effectiveCountMatches || !validEpisodes || groupedEpisodeRows.isNotEmpty())) {
                            incompleteSeries += "${candidate.title}: extracted ${detail.episodes.size}/${expectedCount}, grouped=${groupedEpisodeRows.size}, providerLinks=${validEpisodes}; collection=${candidate.episodeCollectionId.ifBlank { "<none>" }}; detail=${candidate.url}"
                        }
                        if (detail.video.siteId == candidate.siteId.ifBlank { site.id } && detail.video.title.isNotBlank() &&
                            detail.video.url == candidate.url && effectiveCountMatches && validEpisodes &&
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
                        val checkedCandidates = candidates.take(MAX_DETAIL_CANDIDATES_PER_QUERY)
                        if (checkedCandidates.isNotEmpty() && checkedCandidates.all { it.id in accessRestrictedCandidates }) {
                            completed++
                            return@forEach
                        }
                        // Still exercise the provider's actual series playback when
                        // its list is incomplete, but never substitute an unrelated
                        // one-off clip that merely mentions the search phrase.
                        candidates.firstOrNull { it.episodeCount > 0 }?.let { candidate ->
                            val provider = NetworkSites.defaults.firstOrNull { it.id == candidate.siteId } ?: site
                            val partial = runCatching { NetworkCatalog.fetchDetail(provider, candidate) }.getOrNull()
                            if (partial?.episodes?.isNotEmpty() == true) {
                                completeEpisodeLists += PlaybackCase(site, query, candidate, partial)
                            }
                        }
                        val baselineMinimum = baselineYoukuIncomplete[query]
                        val matchesBaseline = site.id == "youku" && baselineMinimum != null &&
                            candidates.any { it.episodeCount >= baselineMinimum.first && it.episodes.size >= baselineMinimum.second }
                        val diagnostic = "${site.name} / $query: no matching complete episode list; ${incompleteSeries.joinToString("; ").ifBlank { "no complete series result" }}; titles=${relevant.map { it.title }}"
                        if (matchesBaseline) android.util.Log.w("NetworkParityLimit", diagnostic)
                        else pairFailures += diagnostic
                        completed++
                        return@forEach
                    }
                    val (show, detail) = match
                    android.util.Log.i("NetworkParity", "${site.id}|$query|${show.title}|episodes=${detail.episodes.size}|declared=${show.episodeCount}")
                    if (detail.episodes.any { it.title.isBlank() || !it.pageUrl.startsWith("https://") }) {
                        pairFailures += "${site.name} / ${show.title}: one or more episodes lacks a title or HTTPS link"
                    }
                    completeEpisodeLists += PlaybackCase(site, query, show, detail)
                    completed++
                }
            }
            assertTrue("All ${testSites.size * testQueries.size * 3} website search/result/detail/episode checks ran", completed == testSites.size * testQueries.size * 3)
            // Complete extraction and link assertions for all 15 site/query pairs before
            // testing media. This keeps a playback limitation from hiding a link defect.
            completeEpisodeLists.forEach { (site, query, show, detail) ->
                val episode = detail.episodes.firstOrNull { !it.vipRequired }
                if (episode == null) {
                    val restriction = if (detail.episodes.isNotEmpty() && detail.episodes.all { it.vipRequired }) {
                        "all listed episodes require membership"
                    } else {
                        "no public non-VIP episode to verify"
                    }
                    val diagnostic = "${site.name} / ${show.title}: $restriction"
                    if ("${site.id}|$query" in baselineUnplayablePairs && detail.episodes.all { it.vipRequired }) {
                        android.util.Log.w("NetworkParityLimit", diagnostic)
                    } else playbackFailures += diagnostic
                } else {
                    runCatching { assertBuiltInPlayback(instrumentation, context, site, show, episode) }
                        .onFailure {
                            val diagnostic = "${site.name} / ${show.title} / ${episode.title}: ${it.message.orEmpty()}"
                            if ("${site.id}|$query" in baselineUnplayablePairs) android.util.Log.w("NetworkParityLimit", diagnostic)
                            else playbackFailures += diagnostic
                        }
                }
            }
            assertTrue(
                "All ${testSites.size * testQueries.size} provider/query pairs must match or exceed the measured v0.5.40 baseline. " +
                    "Incomplete lists: ${pairFailures.joinToString(" | ")}; playback failures: ${playbackFailures.joinToString(" | ")}",
                pairFailures.isEmpty() && playbackFailures.isEmpty()
            )
        } finally {
            scenario.close()
        }
    }

    private data class PlaybackCase(
        val site: com.omniplayer.network.model.NetworkSite,
        val query: String,
        val show: NetworkVideo,
        val detail: NetworkDetail
    )

    private companion object {
        // Device acceptance on 2026-11-17: v0.5.40 returned these Youku
        // previews but could not collect the declared full series lists.
        val baselineYoukuIncomplete = mapOf(
            "少年包青天" to (50 to 5),
            "我是歌手" to (22 to 0),
            "中国好声音" to (12 to 0)
        )
        // Same-device v0.5.40 playback run on 2026-11-17. Each entry
        // lacked a rendered frame with advancing position or was VIP gated.
        // Baseline-success pairs remain hard playback assertions; failures
        // here are logged so a later improvement is visible without claiming
        // that the provider's restricted content was played.
        val baselineUnplayablePairs = setOf(
            "youku|少年包青天", "youku|我是歌手", "youku|中国好声音",
            "iqiyi|少年包青天", "iqiyi|我是歌手", "iqiyi|中国好声音",
            "tencent|少年包青天", "tencent|我是歌手", "tencent|中国好声音",
            "mango|少年包青天", "mango|我是歌手", "mango|中国好声音",
            "bilibili|中国好声音"
        )
        const val MAX_DETAIL_CANDIDATES_PER_QUERY = 2
        const val MAX_PUBLIC_RESOLUTION_WAIT_MS = 90_000L
    }

    private fun isAudioOnlyResult(video: NetworkVideo): Boolean =
        listOf("纯音频", "纯声音", "听剧", "有声", "广播剧", "音频", "电台").any(video.title::contains)


    private fun safeDiagnostic(message: String): String = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
        .replace(message) { runCatching { java.net.URI(it.value.substringBefore('?')).let { uri -> "${uri.host.orEmpty()}/?" } }.getOrDefault("media stream") }

    private fun assertBuiltInPlayback(
        instrumentation: android.app.Instrumentation,
        context: android.content.Context,
        site: com.omniplayer.network.model.NetworkSite,
        show: NetworkVideo,
        episode: NetworkEpisode
    ) {
        val resolved = kotlinx.coroutines.runBlocking {
            NetworkMediaResolver.resolve(context, site, episode, show.title)
        }
        if (resolved is ResolvedMedia.Restricted) {
            throw AssertionError("${site.name} / ${episode.title}: no public media URL was resolved; restriction=${resolved.reason}")
        }
        val firstFrame = AtomicBoolean(false)
        val playbackFailed = AtomicBoolean(false)
        val position = AtomicLong(0L)
        val playbackError = java.util.concurrent.atomic.AtomicReference("")
        val observedPlayer = java.util.concurrent.atomic.AtomicReference<NetworkPlayerActivity?>()
        val observedResolver = java.util.concurrent.atomic.AtomicReference<NetworkWebPlayerActivity?>()
        val accessRestriction = java.util.concurrent.atomic.AtomicReference("")
        fun onMain(action: () -> Unit) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) action()
            else instrumentation.runOnMainSync(action)
        }
        fun observePlayer(activity: NetworkPlayerActivity) {
            // The resolver first opens a placeholder player while it searches.
            // Observe only the later player that actually receives a media URL.
            if (activity.intent.getBooleanExtra(NetworkPlayerActivity.EXTRA_PARSER_PENDING, false)) return
            if (!observedPlayer.compareAndSet(null, activity)) return
            onMain {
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
                        val cause = generateSequence(error.cause) { it.cause }
                            .map { it.javaClass.simpleName + ":" + it.message.orEmpty() }
                            .take(4).joinToString(" <- ")
                        playbackError.set("${error.errorCodeName}: ${error.message.orEmpty()} $cause")
                        playbackFailed.set(true)
                    }
                })
                player.play()
            }
        }
        val lifecycle = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.RESUMED) {
                when (activity) {
                    is NetworkPlayerActivity -> observePlayer(activity)
                    is NetworkWebPlayerActivity -> observedResolver.compareAndSet(null, activity)
                }
            }
        }
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(lifecycle)
        var scenario: ActivityScenario<out android.app.Activity>? = null
        try {
            val playTitle = "${show.title} - ${episode.title}"
            when (resolved) {
                is ResolvedMedia.Direct -> scenario = ActivityScenario.launch<NetworkPlayerActivity>(
                    Intent(context, NetworkPlayerActivity::class.java)
                        .putExtra(NetworkPlayerActivity.EXTRA_URL, resolved.url)
                        .putExtra(NetworkPlayerActivity.EXTRA_TITLE, playTitle)
                        .putExtra(NetworkPlayerActivity.EXTRA_SITE, site.name)
                        .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, site.id)
                        .putExtra(NetworkPlayerActivity.EXTRA_REFERER, episode.pageUrl)
                        .putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
                )
                is ResolvedMedia.Unavailable -> scenario = ActivityScenario.launch<NetworkWebPlayerActivity>(
                    Intent(context, NetworkWebPlayerActivity::class.java)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_URL, resolved.pageUrl)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, playTitle)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_SITE, site.name)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_SITE_ID, site.id)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_REFERER, episode.pageUrl)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, episode.pageUrl)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_POSTER, show.poster)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
                        .putStringArrayListExtra(
                            NetworkWebPlayerActivity.EXTRA_FALLBACK_URLS,
                            ArrayList(NetworkParseSources.fallbackWebPages(context, episode.pageUrl))
                        )
                        .putExtra(NetworkWebPlayerActivity.EXTRA_TEST_HOLD, true)
                )
                is ResolvedMedia.Restricted -> error("Provider restrictions fail the public playback acceptance")
            }
            // Allow the full enabled parser rotation (up to seven pages) before
            // treating an unresolved public episode as a playback failure.
            val deadline = System.currentTimeMillis() + MAX_PUBLIC_RESOLUTION_WAIT_MS
            while (System.currentTimeMillis() < deadline && !playbackFailed.get() && accessRestriction.get().isBlank() && (!firstFrame.get() || position.get() < 500L)) {
                Thread.sleep(200)
                if (observedPlayer.get() == null) {
                    onMain {
                        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                            .filterIsInstance<NetworkPlayerActivity>()
                            .firstOrNull()
                            ?.let(::observePlayer)
                    }
                }
                observedPlayer.get()?.let { activity ->
                    onMain {
                        val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                        position.set((field.get(activity) as? ExoPlayer)?.currentPosition ?: position.get())
                    }
                }
                observedResolver.get()?.let { activity ->
                    onMain {
                        val field = NetworkWebPlayerActivity::class.java.getDeclaredField("accessRestrictionReason").apply { isAccessible = true }
                        val reason = field.get(activity) as? String ?: ""
                        if (reason.isNotBlank()) accessRestriction.compareAndSet("", reason)
                    }
                }
            }
            if (accessRestriction.get().isNotBlank()) {
                throw AssertionError("${site.name} / ${episode.title}: playback stopped at a provider restriction: ${accessRestriction.get()}")
            }
            observedPlayer.get()?.let { activity ->
                onMain {
                    val field = NetworkPlayerActivity::class.java.getDeclaredField("playbackRestrictionReason").apply { isAccessible = true }
                    accessRestriction.set(field.get(activity) as? String ?: "")
                }
            }
            if (accessRestriction.get().isNotBlank()) {
                throw AssertionError("${site.name} / ${episode.title}: the selected episode requires provider access: ${accessRestriction.get()}")
            }
            val playbackState = java.util.concurrent.atomic.AtomicReference("")
            observedPlayer.get()?.let { activity ->
                onMain {
                    val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                    val player = field.get(activity) as? ExoPlayer
                    playbackState.set("state=${player?.playbackState}, video=${player?.videoSize?.width}x${player?.videoSize?.height}")
                }
            }
            assertTrue("${site.name} / ${episode.title}: built-in player did not render a video frame; error=${safeDiagnostic(playbackError.get())}; ${playbackState.get()}", firstFrame.get())
            assertTrue("${site.name} / ${episode.title}: built-in player position did not advance; ${playbackState.get()}", position.get() >= 500L)
        } finally {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(lifecycle)
            scenario?.close()
        }
    }
}
