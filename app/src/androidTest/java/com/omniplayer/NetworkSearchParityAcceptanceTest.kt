package com.omniplayer

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.network.NetworkDetail
import com.omniplayer.network.NetworkSearchAcceptance
import com.omniplayer.network.NetworkSites
import kotlinx.coroutines.runBlocking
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
            sites.forEach { site ->
                queries.forEach { query ->
                    val searchUrl = site.searchUrl(query)
                    val result = NetworkSearchAcceptance.fetch(activity!!, site, searchUrl)
                    android.util.Log.i("NetworkParityRows", "${site.id}|$query|${result.take(15).map { it.title + "#" + it.episodeCount + "/" + it.episodes.size }}")

                    assertTrue("${site.name} / $query: website-backed search returned results", result.isNotEmpty())
                    assertTrue("${site.name} / $query: every result belongs to the selected website", result.all { it.siteId == site.id })
                    assertTrue("${site.name} / $query: every displayed result has a title and HTTPS detail URL", result.all { it.title.isNotBlank() && it.url.startsWith("https://") })
                    assertTrue("${site.name} / $query: duplicate result URLs are removed", result.map { it.url }.distinct().size == result.size)
                    completed++

                    val normalizedQuery = query.filterNot(Char::isWhitespace)
                    val relevant = result.filter { it.title.filterNot(Char::isWhitespace).contains(normalizedQuery) }
                    assertTrue("${site.name} / $query: native result titles retain the searched phrase; got=${result.map { it.title }}", relevant.isNotEmpty())
                    assertTrue("${site.name} / $query: each search card maps to an HTTPS detail URL with a title", result.all { it.title.isNotBlank() && it.url.startsWith("https://") })
                    completed++

                    val candidates = relevant.sortedWith(compareByDescending<com.omniplayer.network.NetworkVideo> { it.episodes.size }.thenByDescending { it.episodeCount })
                    var verified: Pair<com.omniplayer.network.NetworkVideo, NetworkDetail>? = null
                    for (candidate in candidates) {
                        val detail = runCatching { com.omniplayer.network.NetworkCatalog.fetchDetail(site, candidate) }.getOrNull() ?: continue
                        val countMatches = candidate.episodeCount == 0 || detail.episodes.size <= candidate.episodeCount
                        val validEpisodes = detail.episodes.isNotEmpty() && detail.episodes.all {
                            it.title.isNotBlank() && it.pageUrl.startsWith("https://")
                        }
                        if (detail.video.siteId == site.id && detail.video.title.isNotBlank() &&
                            detail.video.url == candidate.url && countMatches && validEpisodes) {
                            verified = candidate to detail
                            break
                        }
                    }
                    val (show, detail) = verified ?: throw AssertionError(
                        "${site.name} / $query: no matching search result has a reachable detail page with selectable HTTPS episodes; titles=${relevant.map { it.title }}"
                    )
                    android.util.Log.i("NetworkParity", "${site.id}|$query|${show.title}|episodes=${detail.episodes.size}|declared=${show.episodeCount}")
                    completed++
                }
            }
            assertTrue("All 45 website search/result/detail/episode checks ran", completed == 45)
        } finally {
            scenario.close()
        }
    }
}
