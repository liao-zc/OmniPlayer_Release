package com.omniplayer.network

import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Opt-in live provider check. It runs in the network module's JVM and never starts the app
 * or an emulator. A case passes only after public video bytes or a video-bearing manifest respond.
 */
class NetworkOnlineAcceptanceTest {
    @Test
    fun fiveProvidersAndThreeQueriesResolvePlayablePublicVideoMedia() {
        assumeTrue(
            "Live provider checks are opt-in; pass -PnetworkOnlineAcceptance=true",
            System.getProperty("omni.network.onlineAcceptance") == "true"
        )

        val expectedProviderIds = setOf("youku", "iqiyi", "tencent", "mango", "bilibili")
        val selectedSite = System.getProperty("omni.network.site").orEmpty()
        val selectedQuery = System.getProperty("omni.network.query").orEmpty()
        val providers = NetworkSites.defaults.filter { it.id in expectedProviderIds }
        assertTrue("All five built-in providers must be available", providers.map { it.id }.toSet() == expectedProviderIds)
        assertTrue("Unknown provider filter: $selectedSite", selectedSite.isBlank() || selectedSite in expectedProviderIds)

        val allQueries = listOf("少年包青天", "我是歌手", "中国好声音")
        val sites = providers.filter { selectedSite.isBlank() || it.id == selectedSite }
        val queries = allQueries.filter { selectedQuery.isBlank() || it == selectedQuery }
        assertTrue("Unknown query filter: $selectedQuery", selectedQuery.isBlank() || selectedQuery in allQueries)
        val failures = mutableListOf<String>()

        sites.forEach siteLoop@{ site ->
            queries.forEach queryLoop@{ query ->
                val results = runCatching { NetworkCatalog.fetch(site, site.searchUrl(query)) }
                    .onFailure { failures += "${site.id}/${query}: search failed: ${it.javaClass.simpleName}" }
                    .getOrDefault(emptyList())
                    .filter { it.siteId == site.id || it.searchSiteId == site.id }
                val normalizedQuery = query.filterNot(Char::isWhitespace)
                val matching = results.filter {
                    it.title.filterNot(Char::isWhitespace).contains(normalizedQuery)
                }
                if (matching.isEmpty()) {
                    failures += "${site.id}/${query}: no provider-owned result retaining query identity"
                    return@queryLoop
                }

                val candidates = matching.sortedWith(
                    compareByDescending<NetworkVideo> { video ->
                        video.vipRequired || video.episodes.any(NetworkAccessMetadata::isVipEpisode)
                    }.thenByDescending { it.episodes.size }
                        .thenByDescending { it.episodeCount }
                ).take(MAX_SERIES_CANDIDATES)
                var extractedPublicNormal = false
                var identifiedVipLabel = false
                val gateEvidence = linkedSetOf<String>()
                var lastReason = "no official episode page"
                candidateLoop@ for (video in candidates) {
                    val provider = NetworkSites.defaults.firstOrNull { it.id == video.siteId } ?: site
                    val detail = runCatching { NetworkCatalog.fetchDetail(provider, video) }
                        .onFailure { lastReason = "detail failed: ${it.javaClass.simpleName}" }
                        .getOrNull()
                        ?.takeIf { it.video.siteId == provider.id && it.video.url == video.url }
                        ?: continue
                    if (detail.accessRestriction.isNotBlank()) {
                        gateEvidence += detail.accessRestriction
                        lastReason = "provider restriction: ${detail.accessRestriction}"
                    }
                    val episodes = detail.episodes.asSequence()
                        .filter { episode -> episode.title.isNotBlank() && NetworkCatalog.isOfficialSitePage(provider, episode.pageUrl) }
                        .distinctBy { it.pageUrl }
                        .toList()
                    if (episodes.isEmpty()) continue

                    val vipEpisodes = episodes.filter(NetworkAccessMetadata::isVipEpisode)
                    if (video.vipRequired || vipEpisodes.isNotEmpty()) {
                        identifiedVipLabel = true
                        gateEvidence += "provider VIP metadata"
                    }
                    // Do not resolve or request media for provider-marked VIP episodes.
                    for (episode in sampleByAccessClass(episodes.filterNot(NetworkAccessMetadata::isVipEpisode))) {
                        val resolution = NetworkCatalog.resolveEpisodeMediaProbeResult(provider, episode)
                        if (resolution.accessRestriction.isNotBlank()) {
                            gateEvidence += resolution.accessRestriction
                            lastReason = "provider restriction: ${resolution.accessRestriction}"
                            continue
                        }
                        val mediaUrl = resolution.mediaUrl
                        if (mediaUrl.isBlank() || !NetworkCatalog.isPublicDirectMedia(mediaUrl)) {
                            lastReason = "no direct public media address"
                            continue
                        }
                        if (verifyVideoPayload(mediaUrl, episode.pageUrl)) {
                            extractedPublicNormal = true
                            break@candidateLoop
                        }
                        lastReason = "media address returned no verifiable public video payload"
                    }
                }
                if (!extractedPublicNormal) failures += "${site.id}/${query}: no verified publicly accessible normal video payload ($lastReason)"
                System.out.println(
                    "NetworkGateEvidence ${site.id}|$query|vipLabel=$identifiedVipLabel|gates=${gateEvidence.joinToString(";").ifBlank { "none observed" }}"
                )
            }
        }

        assertTrue(
            "Online extraction acceptance failed; each case needs a provider-matched episode and real video payload: ${failures.joinToString(" | ")}",
            failures.isEmpty()
        )
    }

    private fun verifyVideoPayload(mediaUrl: String, referer: String): Boolean = runCatching {
        when (URI(mediaUrl).path.orEmpty().substringAfterLast('.').lowercase()) {
            "m3u8" -> verifyHlsVideo(mediaUrl, referer)
            "mpd" -> verifyDashVideo(mediaUrl, referer)
            else -> verifyProgressiveVideo(mediaUrl, referer)
        }
    }.getOrDefault(false)

    private fun verifyProgressiveVideo(mediaUrl: String, referer: String): Boolean {
        val first = requestBytes(mediaUrl, referer, "bytes=0-1048575") ?: return false
        val contentType = first.contentType.orEmpty().lowercase()
        val prefix = first.bytes.asFourCcText()
        val looksLikeContainer = prefix.contains("ftyp") || prefix.startsWith("flv") ||
            first.bytes.startsWithEbml()
        if (!looksLikeContainer || (contentType.isNotBlank() && contentType.startsWith("audio/"))) return false
        if (prefix.contains("vide")) return true

        if (prefix.startsWith("flv")) return first.bytes.size > 5 && (first.bytes[4].toInt() and 0x04) != 0
        if (first.bytes.startsWithEbml()) return contentType.startsWith("video/")

        val last = requestBytes(mediaUrl, referer, "bytes=-1048576") ?: return false
        return last.bytes.asFourCcText().contains("vide")
    }

    private fun verifyHlsVideo(manifestUrl: String, referer: String): Boolean {
        val master = requestText(manifestUrl, referer) ?: return false
        if (!master.trimStart().startsWith("#EXTM3U")) return false
        if (Regex("(?im)^#EXT-X-KEY:.*METHOD=(?!NONE)", RegexOption.IGNORE_CASE).containsMatchIn(master)) return false
        val variant = master.lineSequence().windowed(2)
            .firstOrNull { pair ->
                pair[0].contains("#EXT-X-STREAM-INF", ignoreCase = true) &&
                    Regex("(?i)RESOLUTION=\\d+x\\d+").containsMatchIn(pair[0])
            }?.get(1)?.trim()?.takeIf(String::isNotBlank)
            ?: return false
        val playlistUrl = URI(manifestUrl).resolve(variant).toString()
        val playlist = requestText(playlistUrl, referer) ?: return false
        if (!playlist.trimStart().startsWith("#EXTM3U")) return false
        if (Regex("(?im)^#EXT-X-KEY:.*METHOD=(?!NONE)", RegexOption.IGNORE_CASE).containsMatchIn(playlist)) return false
        val segment = playlist.lineSequence().map(String::trim)
            .firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return false
        val payload = requestBytes(URI(playlistUrl).resolve(segment).toString(), referer, "bytes=0-65535")
            ?.bytes ?: return false
        return payload.hasTransportStreamSync() || payload.asFourCcText().contains("moof") ||
            payload.asFourCcText().contains("styp")
    }

    private fun verifyDashVideo(manifestUrl: String, referer: String): Boolean {
        val mpd = requestText(manifestUrl, referer) ?: return false
        if (!mpd.contains("<MPD", ignoreCase = true)) return false
        return Regex(
            """(?is)<Representation\b[^>]*(?:contentType=["']video["']|mimeType=["']video/|codecs=["'][^"']*(?:avc|hev|hvc|vp0|av01))"""
        ).containsMatchIn(mpd)
    }

    private fun requestText(url: String, referer: String): String? =
        requestBytes(url, referer, null)?.bytes?.toString(Charsets.UTF_8)

    private fun requestBytes(url: String, referer: String, range: String?): Payload? {
        val proxyPort = System.getProperty("omni.search.testProxyPort")?.toIntOrNull()
            ?.takeIf { it in 1..65535 }
        val connection = if (proxyPort == null) {
            URL(url).openConnection()
        } else {
            URL(url).openConnection(
                java.net.Proxy(
                    java.net.Proxy.Type.HTTP,
                    java.net.InetSocketAddress("127.0.0.1", proxyPort)
                )
            )
        } as? HttpURLConnection ?: return null
        return try {
            connection.connectTimeout = HTTP_TIMEOUT_MS
            connection.readTimeout = HTTP_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", ACCEPTANCE_USER_AGENT)
            connection.setRequestProperty("Accept", "*/*")
            if (referer.isNotBlank()) connection.setRequestProperty("Referer", referer)
            if (range != null) connection.setRequestProperty("Range", range)
            val status = connection.responseCode
            if (status !in 200..299) return null
            val stream = connection.inputStream
            val bytes = stream?.use { it.readNBytes(MAX_RESPONSE_BYTES) } ?: return null
            Payload(connection.contentType, bytes)
        } finally {
            connection.disconnect()
        }
    }

    private class Payload(val contentType: String?, val bytes: ByteArray)

    private fun ByteArray.asFourCcText(): String =
        toString(Charsets.ISO_8859_1).lowercase()

    private fun ByteArray.startsWithEbml(): Boolean =
        size >= 4 && this[0] == 0x1A.toByte() && this[1] == 0x45.toByte() &&
            this[2] == 0xDF.toByte() && this[3] == 0xA3.toByte()

    private fun ByteArray.hasTransportStreamSync(): Boolean =
        size > 376 && this[0] == 0x47.toByte() && this[188] == 0x47.toByte() &&
            this[376] == 0x47.toByte()

    private fun sampleByAccessClass(episodes: List<NetworkEpisode>): List<NetworkEpisode> {
        val free = evenlySample(episodes.filterNot(NetworkAccessMetadata::isVipEpisode))
        val vip = evenlySample(episodes.filter(NetworkAccessMetadata::isVipEpisode))
        return buildList {
            repeat(maxOf(free.size, vip.size)) { index ->
                free.getOrNull(index)?.let(::add)
                vip.getOrNull(index)?.let(::add)
            }
        }.distinctBy { it.pageUrl }
    }

    private fun evenlySample(episodes: List<NetworkEpisode>): List<NetworkEpisode> {
        if (episodes.size <= MAX_EPISODES_PER_ACCESS_CLASS) return episodes
        return (0 until MAX_EPISODES_PER_ACCESS_CLASS).map { slot ->
            val index = slot * (episodes.lastIndex) / (MAX_EPISODES_PER_ACCESS_CLASS - 1)
            episodes[index]
        }
    }

    private companion object {
        const val MAX_SERIES_CANDIDATES = 8
        const val MAX_EPISODES_PER_ACCESS_CLASS = 4
        const val HTTP_TIMEOUT_MS = 12_000
        const val MAX_RESPONSE_BYTES = 1_048_576
        const val ACCEPTANCE_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"
    }
}
