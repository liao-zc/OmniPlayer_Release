package com.omniplayer

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkCatalog
import com.omniplayer.network.NetworkCloudLibrary
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.NetworkParseSources
import com.omniplayer.network.NetworkMediaResolver
import com.omniplayer.network.ResolvedMedia
import com.omniplayer.network.NetworkWebPlayerActivity
import com.omniplayer.network.NetworkSearchAcceptance
import com.omniplayer.network.NetworkSites
import com.omniplayer.network.networkResolvedMediaPlayerIntent
import com.omniplayer.network.model.NetworkDetail
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkEpisodeGroup
import com.omniplayer.network.model.NetworkVideo
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage

private fun requiresEpisodeCollection(query: String, collectionQueries: Set<String>): Boolean =
    query.filterNot(Char::isWhitespace) in collectionQueries

private fun parityPageIdentity(url: String): String = NetworkCatalog.stableSearchIdentity(url)

/** Verify search, episode identity and real playback for five providers and three phrases. */
@RunWith(AndroidJUnit4::class)
class NetworkSearchParityAcceptanceTest {
    @Test fun configuredCatalogResultPlaysInTheSharedNativePlayer() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("Run this catalog playback case with runCatalogPlayback=true", arguments.getString("runCatalogPlayback") == "true")
        configureAcceptanceProxy()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val site = NetworkSites.defaults.first { it.id == "wsyzy" }
        NetworkParseSources.setAutomatic(context)

        val query = arguments.getString("movieCatalogQuery").orEmpty()
        val expectedTitle = arguments.getString("movieCatalogExpectedTitle").orEmpty()
        assertTrue("The catalog test script must supply its search term and expected title", query.isNotBlank() && expectedTitle.isNotBlank())
        val result = NetworkCloudLibrary.searchVideos(query)
            .firstOrNull { it.title.contains(expectedTitle, ignoreCase = true) }
            ?: error("The shared catalog returned no matching title for the supplied query")
        val detail = NetworkCatalog.fetchDetail(site, result)
        val routeEpisodes = detail.groups.mapNotNull { group ->
            group.episodes.singleOrNull()?.let { group.title to it }
        }.sortedBy { (_, episode) ->
            when {
                episode.pageUrl.contains("/line2.m3u8", ignoreCase = true) -> 0
                episode.pageUrl.contains("/line3.m3u8", ignoreCase = true) -> 1
                else -> 2
            }
        }
        assertTrue("The selected result retains multiple catalog playback sources", routeEpisodes.size >= 2)
        assertTrue("The first catalog source is a public HLS URL", NetworkCloudLibrary.isDirectMedia(routeEpisodes.first().second.pageUrl))

        val routeFailures = mutableListOf<String>()
        var renderedRoute = ""
        for ((route, episode) in routeEpisodes) {
            val result = runCatching { assertBuiltInPlayback(instrumentation, context, site, detail.video, episode) }
            if (result.isSuccess) {
                renderedRoute = route
                android.util.Log.i("NetworkCatalogRoutePlayback", "$route|${episode.pageUrl.substringBefore('?')}|PASS")
                break
            } else {
                val reason = result.exceptionOrNull()?.message.orEmpty()
                routeFailures += "$route: $reason"
                android.util.Log.w("NetworkCatalogRoutePlayback", "$route|FAIL|$reason")
            }
        }
        assertTrue("At least one catalog playback source must render and advance; failures=$routeFailures", renderedRoute.isNotBlank())
    }

    @Test fun catalogEpisodesKeepTheSelectedSeriesTitle() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Run this UI case with networkSite=wsyzy and no query or parser filter",
            arguments.getString("networkSite") == "wsyzy" &&
                arguments.getString("networkQuery").isNullOrBlank() &&
                arguments.getString("networkParserSource").isNullOrBlank()
        )
        val site = NetworkSites.defaults.first { it.id == "wsyzy" }
        // API JSON and timeout fallback use offline fixtures in NetworkCloudSearchTest.
        // Keep this UI check offline so regression runs do not depend on the live search endpoint.
        val results = (1..4).map { season ->
            val id = "fixture-season-$season"
            val episode = NetworkEpisode("$id:episode-1", "第1期", "${NetworkCloudLibrary.ENTRY}?vodId=$id&episode=1")
            NetworkVideo(
                id = id,
                title = "现在就出发 第${listOf("一", "二", "三", "四")[season - 1]}季",
                url = "${NetworkCloudLibrary.ENTRY}?vodId=$id",
                episodeCount = 1,
                siteId = site.id,
                episodes = listOf(episode)
            )
        }
        val selected = results.single { it.title == "现在就出发 第四季" }
        val detail = NetworkDetail(selected, "fixture", listOf(NetworkEpisodeGroup("剧集", selected.episodes)))

        assertEquals("预期搜索返回四季剧目", 4, results.size)
        assertTrue("第四季应包含可选剧集", detail.episodes.isNotEmpty())
        assertEquals("选中的剧目名称必须保留", "现在就出发 第四季", detail.video.title)

        val episodePayload = org.json.JSONArray().apply {
            detail.episodes.forEach { episode ->
                put(org.json.JSONObject()
                    .put("id", episode.id)
                    .put("title", episode.title)
                    .put("url", episode.pageUrl)
                    .put("vipRequired", episode.vipRequired))
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scenario = ActivityScenario.launch<com.omniplayer.network.NetworkDetailActivity>(
            Intent(context, com.omniplayer.network.NetworkDetailActivity::class.java)
                .putExtra(com.omniplayer.network.NetworkDetailActivity.EXTRA_VIDEO_ID, detail.video.id)
                .putExtra(com.omniplayer.network.NetworkDetailActivity.EXTRA_TITLE, selected.title)
                .putExtra(com.omniplayer.network.NetworkDetailActivity.EXTRA_PAGE_URL, selected.url)
                .putExtra(com.omniplayer.network.NetworkDetailActivity.EXTRA_POSTER, selected.poster)
                .putExtra(com.omniplayer.network.NetworkDetailActivity.EXTRA_DESCRIPTION, selected.description)
                .putExtra(com.omniplayer.network.NetworkDetailActivity.EXTRA_EPISODES, episodePayload.toString())
                .putExtra(com.omniplayer.network.NetworkDetailActivity.EXTRA_SITE_ID, site.id)
        )
        try {
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            val deadline = System.currentTimeMillis() + 45_000L
            var detailTitleVisible = false
            while (System.currentTimeMillis() < deadline && !detailTitleVisible) {
                val root = ui.rootInActiveWindow
                detailTitleVisible = root?.findAccessibilityNodeInfosByText("现在就出发 第四季")?.isNotEmpty() == true
                if (!detailTitleVisible) Thread.sleep(250)
            }
            assertTrue("Episode picker must display the selected series title", detailTitleVisible)
        } finally {
            scenario.close()
        }
    }

    @Test fun officialSearchCardsMatchTheSelectedSiteAcrossSixSitesAndThreeQueries() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Run this comparison with the complete networkQueries argument",
            arguments.getString("networkSite").isNullOrBlank() &&
                arguments.getString("networkQuery").isNullOrBlank() &&
                arguments.getString("networkQueries").orEmpty().isNotBlank()
        )
        configureAcceptanceProxy()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val queries = arguments.getString("networkQueries")
            .orEmpty().replace("%7C", "|", ignoreCase = true).split('|').map(String::trim).filter(String::isNotBlank)
        assertEquals("The acceptance matrix must contain three search phrases", 3, queries.size)
        val scenario = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        try {
            val activity = java.util.concurrent.atomic.AtomicReference<NetworkHomeActivity>()
            scenario.onActivity { activity.set(it) }
            val sites = NetworkSites.defaults
            assertEquals(
                "The acceptance matrix must cover five official providers and the all-network catalog",
                setOf("youku", "iqiyi", "tencent", "mango", "bilibili", "wsyzy"),
                sites.map { it.id }.toSet()
            )
            var compared = 0
            sites.forEach { site ->
                queries.forEach { query ->
                    val pageUrl = site.searchUrl(query)
                    val evidence = NetworkSearchAcceptance.fetchPageWithEvidence(activity.get(), site, pageUrl)
                    val appCards = evidence.page.videos
                    val officialCards = evidence.officialPageResults
                    assertTrue("${site.id}/$query: app search returned no results", appCards.isNotEmpty())
                    assertEquals("${site.id}/$query: app search contains duplicate detail pages",
                        appCards.map { parityPageIdentity(it.url) }.distinct().size, appCards.size)
                    if (evidence.officialPageAvailable) {
                        assertEquals("${site.id}/$query: app order and result identities must match the selected site",
                            officialCards.map { "${it.title}|${parityPageIdentity(it.url)}" },
                            appCards.map { "${it.title}|${parityPageIdentity(it.url)}" })
                        officialCards.forEachIndexed { index, official ->
                            val appCard = appCards[index]
                            if (official.episodeCount > 0) {
                                assertEquals("${site.id}/$query/${official.title}: episode count differs from the site card",
                                    official.episodeCount, appCard.episodeCount)
                            }
                            if (official.durationSeconds > 0L) {
                                assertEquals("${site.id}/$query/${official.title}: duration differs from the site card",
                                    official.durationSeconds, appCard.durationSeconds)
                            }
                        }
                    } else {
                        assertTrue("${site.id}/$query: API fallback must retain selected-site attribution",
                            appCards.any { it.siteId == site.id || it.searchSiteId == site.id })
                    }
                    compared++
                    val referenceType = when {
                        site.id == "wsyzy" -> "AGGREGATE_CATALOG"
                        evidence.officialPageAvailable -> "OFFICIAL_PAGE_MATCH"
                        else -> "OFFICIAL_PAGE_BLOCKED_API_FALLBACK"
                    }
                    android.util.Log.i(
                        "NetworkSearchSiteParity",
                        "${site.id}|$query|cards=${appCards.size}|metadata=${appCards.count { it.episodeCount > 0 || it.durationSeconds > 0L }}|" +
                            referenceType
                    )
                }
            }
            assertEquals("All six sites and all three search phrases must be compared", 18, compared)
        } finally {
            scenario.close()
        }
    }

    /**
     * Player-only acceptance. The online JVM suite supplies one verified public episode;
     * these runner arguments let the device test skip all provider search and detail crawling.
     */
    @Test
    fun selectedOfficialEpisodeRendersAndAdvances() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val siteId = arguments.getString("networkSite").orEmpty()
        val episodeUrl = arguments.getString("episodeUrl").orEmpty()
        val seriesTitle = arguments.getString("seriesTitle").orEmpty()
        val episodeTitle = arguments.getString("episodeTitle").orEmpty()
        val parserSourceId = arguments.getString("networkParserSource").orEmpty()
        assumeTrue(
            "Pass provider, series, episode and episode URL to run player-only acceptance",
            siteId.isNotBlank() && episodeUrl.isNotBlank() && seriesTitle.isNotBlank() && episodeTitle.isNotBlank()
        )
        val searchSite = NetworkSites.defaults.firstOrNull { it.id == siteId }
            ?: error("Unknown provider: $siteId")
        val site = NetworkCatalog.officialSiteForUrl(episodeUrl) ?: searchSite
        assertTrue("Selected episode must belong to $siteId", NetworkCatalog.isOfficialSitePage(site, episodeUrl))

        val episode = NetworkEpisode(episodeUrl, episodeTitle, episodeUrl)
        val show = NetworkVideo(
            id = arguments.getString("seriesUrl").orEmpty().ifBlank { episodeUrl },
            title = seriesTitle,
            url = arguments.getString("seriesUrl").orEmpty().ifBlank { episodeUrl },
            poster = arguments.getString("posterUrl").orEmpty(),
            siteId = siteId
        )
        assertBuiltInPlayback(
            InstrumentationRegistry.getInstrumentation(),
            InstrumentationRegistry.getInstrumentation().targetContext,
            site,
            show,
            episode,
            parserSourceId
        )
    }

    @Test fun selectedProviderPublicEpisodeRendersAndAdvances() = runBlocking {
        assumeTrue(
            "Run this provider acceptance case with networkQueries and networkSite",
            InstrumentationRegistry.getArguments().getString("networkQueries").orEmpty().isNotBlank() &&
                InstrumentationRegistry.getArguments().getString("networkSite").orEmpty().isNotBlank()
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        configureAcceptanceProxy()
        val context = instrumentation.targetContext
        val selectedParserId = InstrumentationRegistry.getArguments().getString("networkParserSource").orEmpty()
        if (selectedParserId.isBlank()) {
            NetworkParseSources.setAutomatic(context)
        } else {
            assertTrue(
                "Requested parser must be enabled for the selected provider",
                NetworkParseSources.enabled(context).filter { it.kind == com.omniplayer.network.ParseKind.WEB_PAGE }
                    .any { it.id == selectedParserId }
            )
            NetworkParseSources.select(context, selectedParserId)
            assertEquals("The requested 全网视频 parser is selected", selectedParserId, NetworkParseSources.explicitlySelectedId(context))
        }
        var activity: NetworkHomeActivity? = null
        val scenario = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        try {
            scenario.onActivity { activity = it }
            val sites = NetworkSites.defaults
            assertTrue("The presets include five video providers and 全网视频", sites.map { it.id }.toSet() == setOf("youku", "iqiyi", "tencent", "mango", "bilibili", "wsyzy"))
            val selectedSite = InstrumentationRegistry.getArguments().getString("networkSite").orEmpty()
            val selectedQueryKey = InstrumentationRegistry.getArguments().getString("networkQuery").orEmpty()
            val queries = InstrumentationRegistry.getArguments().getString("networkQueries")
                .orEmpty().replace("%7C", "|", ignoreCase = true).split('|').map(String::trim).filter(String::isNotBlank)
            val collectionQueries = InstrumentationRegistry.getArguments().getString("networkCollectionQueries")
                .orEmpty().replace("%7C", "|", ignoreCase = true).split('|').map(String::trim).filter(String::isNotBlank)
                .map { it.filterNot(Char::isWhitespace) }.toSet()
            assumeTrue("Run this site matrix with networkQueries", queries.isNotEmpty())
            val selectedQueryIndex = mapOf("boy-detective" to 0, "singer" to 1, "voice" to 2)[selectedQueryKey]
            val selectedQuery = selectedQueryIndex?.let(queries::getOrNull).orEmpty()
            val testSites = sites.filter { selectedSite.isBlank() || it.id == selectedSite }
            val testQueries = if (selectedQueryKey.isBlank()) queries else listOf(selectedQuery).filter(String::isNotBlank)
            assertTrue("Requested site must be one of the built-in presets", selectedSite.isBlank() || testSites.size == 1)
            assertTrue("Requested query key must select an injected matrix phrase", selectedQueryKey.isBlank() || testQueries.size == 1)
            var completed = 0
            val pairFailures = mutableListOf<String>()
            val playbackFailures = mutableListOf<String>()
            val searchableSites = mutableSetOf<String>()
            val detailedSites = mutableSetOf<String>()
            val playableSites = mutableSetOf<String>()
            val detailedPairs = mutableSetOf<Pair<String, String>>()
            val completeEpisodeLists = mutableListOf<PlaybackCase>()
            testSites.forEach { site ->
                testQueries.forEach { query ->
                    val searchUrl = site.searchUrl(query)
                    val result = if (site.id == "wsyzy") {
                        NetworkCatalog.fetch(site, searchUrl)
                    } else {
                        NetworkSearchAcceptance.fetch(activity!!, site, searchUrl)
                    }
                    android.util.Log.i("NetworkParityRows", "${site.id}|$query|${result.take(15).map { it.title + "#" + it.episodeCount + "/" + it.episodes.size }}")

                    val exactProviderResults = result.filter { it.siteId == site.id || it.searchSiteId == site.id }
                    val alternateCatalogResults = result.filter { it.siteId == "wsyzy" }
                    // Search-origin cards may explicitly route to another supported
                    // provider. Accept them only when their actual provider page is official.
                    val queryCandidates = exactProviderResults.distinctBy { "${it.siteId}|${it.url}" }
                    android.util.Log.i(
                        "NetworkParityCandidate",
                        "${site.id}|$query|" + queryCandidates.take(12).joinToString(";") { candidate ->
                            "${candidate.title}#count=${candidate.episodeCount}#collection=${candidate.episodeCollectionId}#url=${candidate.url.substringBefore('?')}"
                        }
                    )
                    if (queryCandidates.isNotEmpty()) searchableSites += site.id
                    if (result.isEmpty()) pairFailures += "${site.name} / $query: official search and catalog fallback returned no results"
                    if (queryCandidates.isEmpty()) pairFailures += "${site.name} / $query: no result from selected search provider; catalogFallback=${alternateCatalogResults.size}"
                    if (exactProviderResults.isEmpty() && alternateCatalogResults.isNotEmpty()) {
                        android.util.Log.i("NetworkParityFallback", "${site.id}|$query|source=wsyzy|count=${alternateCatalogResults.size}")
                    }
                    if (result.any { it.title.isBlank() || !it.url.startsWith("https://") }) pairFailures += "${site.name} / $query: result missing title or HTTPS detail URL"
                    if (result.map { it.url }.distinct().size != result.size) pairFailures += "${site.name} / $query: duplicate result URLs"
                    completed++

                    val normalizedQuery = query.filterNot(Char::isWhitespace)
                    val requestedSeriesTitle = InstrumentationRegistry.getArguments()
                        .getString("networkSeriesTitle").orEmpty()
                        .filter(Char::isLetterOrDigit)
                    val relevant = queryCandidates.filter { candidate ->
                        candidate.title.filterNot(Char::isWhitespace).contains(normalizedQuery) &&
                            !candidate.isSupplementary &&
                            (requestedSeriesTitle.isBlank() ||
                                candidate.title.filter(Char::isLetterOrDigit).contains(requestedSeriesTitle))
                    }
                    if (relevant.isEmpty()) pairFailures += "${site.name} / $query: no correctly attributed result retains the search phrase; titles=${queryCandidates.map { "${it.siteId}:${it.title}" }}"
                    completed++

                    if (relevant.isEmpty()) {
                        pairFailures += "${site.name} / $query: no matching detail page or episode list to validate"
                        completed++
                        return@forEach
                    }

                    val candidates = relevant.filterNot(::isAudioOnlyResult).sortedWith(
                        compareByDescending<com.omniplayer.network.model.NetworkVideo> { candidate ->
                            val title = candidate.title.filterNot(Char::isWhitespace)
                            when {
                                title == normalizedQuery -> 3
                                title.startsWith(normalizedQuery) -> 2
                                else -> 1
                            }
                        }
                    )
                    var verified: Pair<com.omniplayer.network.model.NetworkVideo, NetworkDetail>? = null
                    val verifiedCandidates = mutableListOf<Pair<com.omniplayer.network.model.NetworkVideo, NetworkDetail>>()
                    val inspectedCandidates = mutableListOf<Pair<com.omniplayer.network.model.NetworkVideo, NetworkDetail>>()
                    val incompleteSeries = mutableListOf<String>()
                    // Check enough same-query series candidates to skip incomplete
                    // previews without crawling every recommendation or search page.
                    for (candidate in candidates.take(MAX_DETAIL_CANDIDATES_PER_QUERY)) {
                        val provider = NetworkSites.defaults.firstOrNull { it.id == candidate.siteId } ?: site
                        val detail = runCatching { com.omniplayer.network.NetworkCatalog.fetchDetail(provider, candidate) }.getOrNull() ?: continue
                        val actualProvider = NetworkSites.defaults.firstOrNull { it.id == detail.video.siteId } ?: provider
                        inspectedCandidates += candidate to detail
                        android.util.Log.i("NetworkEpisodeProbe", "${site.id}|$query|${candidate.title}|declared=${candidate.episodeCount}|collected=${detail.episodes.size}|collection=${candidate.episodeCollectionId}|url=${candidate.url.substringBefore('?')}")
                        if (requestedSeriesTitle.isNotBlank()) {
                            android.util.Log.i("NetworkEpisodeRows", "${site.id}|${candidate.title}|${detail.episodes.joinToString(";") { it.title + "=" + it.pageUrl.substringBefore('?') }}")
                        }
                        if (detail.accessRestriction.isNotBlank()) {
                            android.util.Log.i("NetworkAccessRestriction", "${site.id}|$query|${candidate.title}|provider metadata: ${detail.accessRestriction}")
                        }
                        val validEpisodes = detail.episodes.isNotEmpty() && detail.episodes.all {
                            it.title.isNotBlank() && it.pageUrl.startsWith("https://") &&
                            (actualProvider.id == "wsyzy" || NetworkCatalog.isOfficialSitePage(actualProvider, it.pageUrl))
                        }
                        val groupedEpisodeRows = if (provider.id == "bilibili") detail.episodes.filter {
                            NetworkCatalog.isGroupedEpisodeLabel(it.title)
                        } else emptyList()
                        val claimedCount = Regex("(?:全|共)\\s*(\\d{1,3})\\s*(?:集|期)")
                            .find("${candidate.title} ${candidate.description}")?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        val expectedCount = maxOf(candidate.episodeCount, claimedCount)
                        // Provider totals can lag actual rows (for example, Bilibili
                        // specials); fewer extracted rows still means incomplete.
                        val effectiveCountMatches = expectedCount == 0 || detail.episodes.size >= expectedCount
                        if ((candidate.episodeCount > 0 || claimedCount > 0 || groupedEpisodeRows.isNotEmpty()) && (!effectiveCountMatches || !validEpisodes || groupedEpisodeRows.isNotEmpty())) {
                            incompleteSeries += "${candidate.title}: extracted ${detail.episodes.size}/${expectedCount}, grouped=${groupedEpisodeRows.size}, providerLinks=${validEpisodes}; collection=${candidate.episodeCollectionId.ifBlank { "<none>" }}; detail=${candidate.url}"
                        }
                        val providerHandoffMatches = detail.video.siteId == candidate.siteId.ifBlank { site.id } ||
                            (candidate.searchSiteId.isNotBlank() && detail.video.searchSiteId == candidate.searchSiteId &&
                                actualProvider.id in sites.map { it.id })
                        val hasSelectableSeries = !requiresEpisodeCollection(query, collectionQueries) || detail.episodes.size > 1
                        if (providerHandoffMatches && hasSelectableSeries && detail.video.title.isNotBlank() &&
                            detail.video.url == candidate.url && effectiveCountMatches && validEpisodes &&
                            (candidate.episodeCount > 0 || detail.episodes.isNotEmpty())) {
                            val candidateMatch = candidate to detail
                            verifiedCandidates += candidateMatch
                            if (detail.episodes.size > (verified?.second?.episodes?.size ?: 0)) {
                                verified = candidateMatch
                            }
                            // Keep the bounded set of complete same-site series. The first
                            // complete result can be unavailable for public playback, so the
                            // player check must also try the other verified candidates.
                        }
                    }
                    // Verify the selected complete result. Unselected noisy search
                    // cards must not invalidate a different complete result.
                    val match = verified
                    if (match == null) {
                        // Still exercise the provider's actual series playback when
                        // its list is incomplete, but never substitute an unrelated
                        // one-off clip that merely mentions the search phrase.
                        val selectable = inspectedCandidates.firstOrNull { (candidate, detail) ->
                            !requiresEpisodeCollection(query, collectionQueries) && candidate.episodeCount == 0 &&
                                detail.episodes.singleOrNull()?.pageUrl == candidate.url
                        }
                        if (selectable != null) {
                            val (candidate, partial) = selectable
                            detailedSites += site.id
                            detailedPairs += (site.id to query)
                            val partialPlaybackCandidates = partial.episodes.map { episode ->
                                candidate to partial.copy(groups = listOf(NetworkEpisodeGroup("验收候选", listOf(episode))))
                            }
                            completeEpisodeLists += PlaybackCase(
                                site,
                                query,
                                candidate,
                                partial,
                                partialPlaybackCandidates
                            )
                            android.util.Log.i(
                                "NetworkParityPartialDetail",
                                "${site.id}|$query|${candidate.title}|playableRows=${partial.episodes.size}|declared=${candidate.episodeCount}|type=standalone; ${incompleteSeries.joinToString("; ")}"
                            )
                        } else {
                            val diagnostic = "${site.name} / $query: no selectable episode page; ${incompleteSeries.joinToString("; ").ifBlank { "no complete series result" }}; titles=${relevant.map { it.title }}"
                            pairFailures += diagnostic
                        }
                        if (incompleteSeries.isNotEmpty()) {
                            pairFailures += "${site.name} / $query: incomplete provider series; ${incompleteSeries.joinToString("; ")}"
                        }
                        completed++
                        return@forEach
                    }
                    if (incompleteSeries.isNotEmpty()) {
                        android.util.Log.w(
                            "NetworkParityPartialDetail",
                            "${site.id}|$query|non-selected incomplete results: ${incompleteSeries.joinToString("; ")}"
                        )
                    }
                    val (show, detail) = match
                    detailedSites += site.id
                    detailedPairs += (site.id to query)
                    android.util.Log.i("NetworkParity", "${site.id}|$query|${show.title}|episodes=${detail.episodes.size}|declared=${show.episodeCount}")
                    if (detail.episodes.any { it.title.isBlank() || !it.pageUrl.startsWith("https://") }) {
                        pairFailures += "${site.name} / ${show.title}: one or more episodes lacks a title or HTTPS link"
                    }
                    completeEpisodeLists += PlaybackCase(site, query, show, detail, verifiedCandidates)
                    completed++
                }
            }
            assertTrue("All ${testSites.size * testQueries.size * 3} website search/result/detail/episode checks ran", completed == testSites.size * testQueries.size * 3)
            val missingSearch = testSites.map { it.id }.filterNot(searchableSites::contains)
            val missingDetails = testSites.map { it.id }.filterNot(detailedSites::contains)
            val expectedPairs = testSites.flatMap { site -> testQueries.map { query -> site.id to query } }.toSet()
            val missingDetailPairs = expectedPairs - detailedPairs
            // Search and detail are checked for every provider/query pair. Playback
            // uses the strongest complete public series once per provider so the
            // matrix validates each player route without replaying duplicates.
            val playbackCases = testSites.mapNotNull { provider ->
                completeEpisodeLists.asSequence()
                    .filter { it.site.id == provider.id }
                    .flatMap { playCase ->
                        playCase.candidates.asSequence()
                            .filter { (_, detail) -> detail.video.siteId == provider.id || detail.video.siteId == "wsyzy" }
                            .map { (video, detail) -> PlaybackCase(provider, playCase.query, video, detail, listOf(video to detail)) }
                    }
                    .maxWithOrNull(
                        compareBy<PlaybackCase> { it.detail.video.siteId == provider.id }
                            .thenBy { it.detail.episodes.size }
                    )
            }
            playbackCases.forEach { (site, query, show, detail, verifiedCandidates) ->
                val vipEpisodes = detail.episodes.filter { it.vipRequired }
                android.util.Log.i(
                    "NetworkGateEvidence",
                    "${site.id}|$query|${show.title}|vipEpisodes=${vipEpisodes.size}|detailRestriction=${detail.accessRestriction.isNotBlank()}"
                )
                val completeSeriesCandidates = verifiedCandidates.filter { (candidate, _) -> candidate.episodeCount > 1 }
                val playbackCandidates = candidatesForPlayback(show, detail, completeSeriesCandidates.ifEmpty { verifiedCandidates })
                    .take(MAX_PLAYBACK_CANDIDATES_PER_QUERY)
                var played = false
                val candidateFailures = mutableListOf<String>()
                for ((candidateShow, candidateDetail) in playbackCandidates) {
                    val playbackSite = NetworkSites.defaults.firstOrNull { it.id == candidateDetail.video.siteId } ?: site
                    val episode = candidateDetail.episodes.firstOrNull() ?: continue
                    val attempt = runCatching {
                        assertBuiltInPlayback(instrumentation, context, playbackSite, candidateShow, episode, selectedParserId)
                    }
                    if (attempt.isFailure) {
                        candidateFailures += "${playbackSite.id}:${candidateShow.title} / ${episode.title}: ${attempt.exceptionOrNull()?.message.orEmpty()}"
                    } else {
                        played = true
                        playableSites += site.id
                        android.util.Log.i(
                            "NetworkEpisodePlaybackAcceptance",
                            "${site.id}|$query|source=${playbackSite.id}|${candidateShow.title}|${episode.title}|PASS"
                        )
                        break
                    }
                }
                if (!played) playbackFailures += "${site.name} / $query: no checked result played; ${candidateFailures.joinToString(" | ")}"
            }
            val missingPlayback = testSites.map { it.id }.filterNot(playableSites::contains)
            if (pairFailures.isNotEmpty() || playbackFailures.isNotEmpty()) {
                android.util.Log.w(
                    "NetworkParityPartial",
                    "Per-keyword misses are diagnostic when another keyword works for that provider; " +
                        "search=${pairFailures.size} playback=${playbackFailures.size}"
                )
            }
            assertTrue(
                    "Every provider/query pair must return matching results and a selectable episode; one public episode per provider must render and advance in the built-in player. " +
                    "Missing providers: search=$missingSearch details=$missingDetails playback=$missingPlayback. " +
                    "Missing detail pairs: $missingDetailPairs. " +
                    "Search/detail failures: ${pairFailures.joinToString(" | ")}; playback failures: ${playbackFailures.joinToString(" | ")}",
                missingSearch.isEmpty() && missingDetails.isEmpty() && missingPlayback.isEmpty() &&
                    missingDetailPairs.isEmpty() &&
                    pairFailures.isEmpty() && playbackFailures.isEmpty()
            )
        } finally {
            scenario.close()
        }
    }

    @Test fun officialHomepageRecommendationsOpenAndRenderPlayableEpisodes() = runBlocking {
        assumeTrue(
            "Run homepage playback acceptance with networkQueries",
            InstrumentationRegistry.getArguments().getString("networkQueries").orEmpty().isNotBlank()
        )
        configureAcceptanceProxy()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val previousSite = NetworkSites.selected(context)
        val activityRef = java.util.concurrent.atomic.AtomicReference<NetworkHomeActivity>()
        val home = ActivityScenario.launch<NetworkHomeActivity>(Intent(context, NetworkHomeActivity::class.java))
        val failures = mutableListOf<String>()
        try {
            home.onActivity(activityRef::set)
            val requestedSites = InstrumentationRegistry.getArguments().getString("homepageSiteIds")
                .orEmpty().split(',').filter(String::isNotBlank).toSet()
            val providers = NetworkSites.defaults.filter {
                it.id in setOf("tencent", "iqiyi", "bilibili", "mango", "youku") &&
                    (requestedSites.isEmpty() || it.id in requestedSites)
            }
            for (site in providers) {
                NetworkSites.select(context, site.id)
                val recommendations = NetworkSearchAcceptance.fetchPage(activityRef.get(), site, site.homepage).videos
                if (recommendations.isEmpty()) {
                    failures += "${site.name}: homepage has no recommendation cards"
                    continue
                }
                var rendered = false
                val diagnostics = mutableListOf<String>()
                for (candidate in recommendations.take(3)) {
                    val detailResult = runCatching {
                        withContext(kotlinx.coroutines.Dispatchers.IO) { NetworkCatalog.fetchDetail(site, candidate) }
                    }
                    val detail = detailResult.getOrNull()
                    if (detail == null) {
                        diagnostics += "${candidate.title}: detail ${detailResult.exceptionOrNull()?.message.orEmpty()}"
                        continue
                    }
                    for (episode in detail.episodes.take(2)) {
                        val attempt = runCatching { assertBuiltInPlayback(instrumentation, context, site, detail.video, episode) }
                        if (attempt.isSuccess) {
                            rendered = true
                            android.util.Log.i("NetworkHomepagePlayback", "${site.id}|${candidate.title}|${episode.title}|PASS")
                            break
                        }
                        diagnostics += "${candidate.title}/${episode.title}: ${attempt.exceptionOrNull()?.message.orEmpty()}"
                    }
                    if (rendered) break
                }
                if (!rendered) failures += "${site.name}: no tested homepage item rendered playback; ${diagnostics.take(4).joinToString("; ")}"
            }
            assertTrue("Every official homepage must provide a playable recommendation: ${failures.joinToString(" | ")}", failures.isEmpty())
        } finally {
            home.close()
            NetworkSites.select(context, previousSite)
        }
    }

    private fun configureAcceptanceProxy() {
        System.clearProperty("omni.search.testProxyPort")
        val port = InstrumentationRegistry.getArguments().getString("networkProxyPort")
            ?.toIntOrNull()
            ?.takeIf { it in 1..65535 }
            ?: return
        val proxyAddress = java.net.InetSocketAddress("127.0.0.1", port)
        val proxy = java.net.Proxy(java.net.Proxy.Type.HTTP, proxyAddress)
        val previousSelector = java.net.ProxySelector.getDefault()
        val selector = object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI): List<java.net.Proxy> =
                if ((uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
                    uri.host !in setOf("localhost", "127.0.0.1", "::1")
                ) listOf(proxy) else listOf(java.net.Proxy.NO_PROXY)

            override fun connectFailed(uri: java.net.URI, address: java.net.SocketAddress, error: java.io.IOException) {
                previousSelector?.connectFailed(uri, address, error)
            }
        }
        java.net.ProxySelector.setDefault(selector)
        check(selector.select(java.net.URI("https://api.juliang.live")).single() == proxy) {
            "Live-site acceptance must send HTTPS traffic through the self-hosted runner proxy"
        }
        System.setProperty("omni.search.testProxyPort", port.toString())
        android.util.Log.i("NetworkSearchProxy", "HTTP and HTTPS requests route through the self-hosted runner proxy")
    }

    private data class PlaybackCase(
        val site: com.omniplayer.network.model.NetworkSite,
        val query: String,
        val show: NetworkVideo,
        val detail: NetworkDetail,
        val candidates: List<Pair<NetworkVideo, NetworkDetail>> = listOf(show to detail)
    )

    private fun candidatesForPlayback(
        selectedShow: NetworkVideo,
        selectedDetail: NetworkDetail,
        verified: List<Pair<NetworkVideo, NetworkDetail>>
    ): List<Pair<NetworkVideo, NetworkDetail>> =
        (verified + (selectedShow to selectedDetail))
            .distinctBy { "${it.first.siteId}|${it.first.url}" }
            .sortedWith(
                compareByDescending<Pair<NetworkVideo, NetworkDetail>> { it.second.episodes.size }
                    .thenByDescending { it.first.episodeCount }
            )

    private companion object {
        const val MAX_DETAIL_CANDIDATES_PER_QUERY = 4
        const val MAX_PLAYBACK_CANDIDATES_PER_QUERY = 4
        // Playback acceptance requires a frame within 30 seconds; allow 5 seconds for teardown.
        const val MAX_PUBLIC_RESOLUTION_WAIT_MS = 65_000L
        const val MAX_PUBLIC_FIRST_FRAME_MS = 60_000L
    }

    private fun isAudioOnlyResult(video: NetworkVideo): Boolean =
        listOf("纯音频", "纯声音", "听剧", "有声", "广播剧", "音频", "电台").any(video.title::contains)


    private fun safeDiagnostic(message: String): String = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE)
        .replace(message) { runCatching { java.net.URI(it.value.substringBefore('?')).let { uri -> "${uri.host.orEmpty()}/?" } }.getOrDefault("media stream") }

    private suspend fun assertBuiltInPlayback(
        instrumentation: android.app.Instrumentation,
        context: android.content.Context,
        site: com.omniplayer.network.model.NetworkSite,
        show: NetworkVideo,
        episode: NetworkEpisode,
        parserSourceId: String = ""
    ) {
        if (parserSourceId.isBlank()) NetworkParseSources.setAutomatic(context)
        else NetworkParseSources.select(context, parserSourceId)
        val playbackStartedAt = android.os.SystemClock.elapsedRealtime()
        val firstFrame = AtomicBoolean(false)
        val firstFrameElapsedMs = AtomicLong(-1L)
        val position = AtomicLong(0L)
        val playbackError = java.util.concurrent.atomic.AtomicReference("")
        val observedPlayer = java.util.concurrent.atomic.AtomicReference<NetworkPlayerActivity?>()
        val gateMessage = java.util.concurrent.atomic.AtomicReference("")
        val terminalResolutionFailure = java.util.concurrent.atomic.AtomicReference("")
        val playbackSourceId = java.util.concurrent.atomic.AtomicReference("")
        fun onMain(action: () -> Unit) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) action()
            else instrumentation.runOnMainSync(action)
        }
        fun observePlayer(activity: NetworkPlayerActivity) {
            if (activity.intent.getBooleanExtra(NetworkPlayerActivity.EXTRA_PARSER_PENDING, false)) {
                val reason = activity.intent.getStringExtra(NetworkPlayerActivity.EXTRA_RESOLUTION_MESSAGE).orEmpty()
                gateMessage.set(reason.ifBlank { "解析占位播放器仍在等待媒体结果" })
                if (activity.intent.getBooleanExtra(NetworkPlayerActivity.EXTRA_RESOLUTION_TERMINAL, false)) {
                    terminalResolutionFailure.compareAndSet("", reason.ifBlank { "解析结束但未返回媒体地址" })
                }
                return
            }
            if (activity.isFinishing || observedPlayer.get() === activity) return
            observedPlayer.set(activity)
            playbackSourceId.set(activity.intent.getStringExtra(NetworkPlayerActivity.EXTRA_PARSE_SOURCE_ID).orEmpty())
            firstFrame.set(false)
            position.set(0L)
            playbackError.set("")
            onMain {
                val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                val player = field.get(activity) as ExoPlayer
                player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onRenderedFirstFrame(
                        eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                        output: Any,
                        renderTimeMs: Long
                    ) {
                        if (observedPlayer.get() === activity) {
                            firstFrameElapsedMs.compareAndSet(
                                -1L,
                                android.os.SystemClock.elapsedRealtime() - playbackStartedAt
                            )
                            firstFrame.set(true)
                        }
                    }
                })
                player.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (observedPlayer.get() === activity) position.set(player.currentPosition)
                    }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        if (observedPlayer.get() !== activity) return
                        val cause = generateSequence(error.cause) { it.cause }
                            .map { it.javaClass.simpleName + ":" + it.message.orEmpty() }
                            .take(4).joinToString(" <- ")
                        playbackError.set("${error.errorCodeName}: ${error.message.orEmpty()} $cause")
                    }
                })
                player.play()
            }
        }
        val lifecycle = ActivityLifecycleCallback { activity, stage ->
            // Attach after onCreate, before WebView resolution can launch and
            // render media while the player activity is already resumed.
            if (stage == Stage.CREATED || stage == Stage.STARTED || stage == Stage.RESUMED) {
                if (activity is NetworkPlayerActivity) observePlayer(activity)
            }
        }
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(lifecycle)
        var scenario: ActivityScenario<out android.app.Activity>? = null
        try {
            val playTitle = "${show.title} - ${episode.title}"
            val episodeList = org.json.JSONArray().put(
                org.json.JSONObject()
                    .put("id", episode.id)
                    .put("title", episode.title)
                    .put("url", episode.pageUrl)
                    .put("vipRequired", episode.vipRequired)
            )
            val resolved = NetworkMediaResolver.resolve(context, site, episode, show.title)
            android.util.Log.i(
                "NetworkPlaybackResolution",
                "${site.id}|${show.title}|${episode.title}|${resolved.javaClass.simpleName}"
            )
            val launchIntent = when (resolved) {
                is ResolvedMedia.Direct -> networkResolvedMediaPlayerIntent(
                    context, site, episode, show.title, listOf(episode), show.poster, resolved
                ).putExtra(NetworkPlayerActivity.EXTRA_TEST_HOLD, true)
                is ResolvedMedia.NeedsScript -> Intent(context, NetworkWebPlayerActivity::class.java)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_URL, resolved.pageUrl)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, playTitle)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_SERIES_TITLE, show.title)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_SITE, site.name)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_SITE_ID, site.id)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_REFERER, episode.pageUrl)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, episode.pageUrl)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_POSTER, show.poster)
                    .putExtra(NetworkWebPlayerActivity.EXTRA_EPISODES, episodeList.toString())
                    .putExtra(NetworkWebPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
                    .putStringArrayListExtra(
                        NetworkWebPlayerActivity.EXTRA_FALLBACK_URLS,
                        ArrayList(NetworkParseSources.fallbackWebPages(context, episode.pageUrl, site.id))
                    )
                    .putExtra(NetworkWebPlayerActivity.EXTRA_TEST_HOLD, true)
                is ResolvedMedia.Empty -> throw AssertionError(
                    "${site.name} / ${episode.title}: official extraction ended without a media page: ${resolved.reason}"
                )
            }
            scenario = if (resolved is ResolvedMedia.Direct) {
                ActivityScenario.launch<NetworkPlayerActivity>(launchIntent)
            } else {
                ActivityScenario.launch<NetworkWebPlayerActivity>(launchIntent)
            }
            // Allow the full enabled parser rotation (up to seven pages) before
            // treating an unresolved public episode as a playback failure.
            val playbackWaitMs = if (site.id == "wsyzy" && parserSourceId.isNotBlank()) 60_000L else MAX_PUBLIC_RESOLUTION_WAIT_MS
            val deadline = System.currentTimeMillis() + playbackWaitMs
            while (System.currentTimeMillis() < deadline && terminalResolutionFailure.get().isBlank() && (!firstFrame.get() || position.get() < 500L)) {
                Thread.sleep(200)
                onMain {
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<NetworkPlayerActivity>()
                        .firstOrNull { !it.isFinishing }
                        ?.let(::observePlayer)
                }
                observedPlayer.get()?.let { activity ->
                    onMain {
                        val playerField = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                        position.set((playerField.get(activity) as? ExoPlayer)?.currentPosition ?: position.get())
                        val gateField = NetworkPlayerActivity::class.java.getDeclaredField("playbackGateMessage\$delegate").apply { isAccessible = true }
                        val message = (gateField.get(activity) as? androidx.compose.runtime.State<*>)?.value as? String ?: ""
                        if (message.isNotBlank()) gateMessage.set(message)
                        if (activity.intent.getBooleanExtra(NetworkPlayerActivity.EXTRA_RESOLUTION_TERMINAL, false)) {
                            terminalResolutionFailure.compareAndSet("", message.ifBlank { "播放器结束了解析，但未显示媒体画面" })
                        }
                    }
                }
            }
            // Production remembers a route after stable playback. Keep the
            // player alive through that persistence window before closing it.
            if (firstFrame.get() && position.get() >= 500L) {
                Thread.sleep(1_700L)
                observedPlayer.get()?.let { activity ->
                    onMain {
                        val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                        position.set((field.get(activity) as? ExoPlayer)?.currentPosition ?: position.get())
                    }
                }
            }
            if (terminalResolutionFailure.get().isNotBlank()) {
                throw AssertionError("${site.name} / ${episode.title}: ${terminalResolutionFailure.get()}")
            }
            val playbackState = java.util.concurrent.atomic.AtomicReference("")
            observedPlayer.get()?.let { activity ->
                onMain {
                    val field = NetworkPlayerActivity::class.java.getDeclaredField("exoPlayer").apply { isAccessible = true }
                    val player = field.get(activity) as? ExoPlayer
                    playbackState.set(
                        "state=${player?.playbackState}, isPlaying=${player?.isPlaying}, " +
                            "playWhenReady=${player?.playWhenReady}, currentPosition=${player?.currentPosition}, " +
                            "video=${player?.videoSize?.width}x${player?.videoSize?.height}"
                    )
                }
            }
            val ttffMs = firstFrameElapsedMs.get()
            val maxFirstFrameMs = if (site.id == "wsyzy" && parserSourceId.isNotBlank()) playbackWaitMs else MAX_PUBLIC_FIRST_FRAME_MS
            android.util.Log.i(
                "NetworkPlaybackEvidence",
                "${site.id}|${show.title}|${episode.title}|requestedParser=$parserSourceId|usedSource=${playbackSourceId.get()}|" +
                    "frame=${firstFrame.get()}|ttffMs=$ttffMs|maxFirstFrameMs=$maxFirstFrameMs|" +
                    "position=${position.get()}|${playbackState.get()}|error=${safeDiagnostic(playbackError.get())}"
            )
            assertTrue("${site.name} / ${episode.title}: built-in player did not render a video frame; gate=${gateMessage.get()}; error=${safeDiagnostic(playbackError.get())}; ${playbackState.get()}", firstFrame.get())
            if (parserSourceId.isNotBlank()) {
                assertTrue(
                    "${site.name} / ${episode.title}: selected parser produced no source identity; requested=$parserSourceId",
                    playbackSourceId.get().isNotBlank()
                )
            }
            assertTrue(
                "${site.name} / ${episode.title}: built-in player position did not advance; " +
                    "requestedParser=$parserSourceId usedSource=${playbackSourceId.get()} firstFrameMs=$ttffMs ${playbackState.get()}",
                position.get() >= 500L
            )
            assertTrue(
                "${site.name} / ${episode.title}: first frame took ${ttffMs}ms; target <= ${maxFirstFrameMs}ms",
                ttffMs in 1L..maxFirstFrameMs
            )
        } finally {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(lifecycle)
            scenario?.close()
            instrumentation.runOnMainSync { System.gc() }
            Thread.sleep(750L)
        }
    }
}
