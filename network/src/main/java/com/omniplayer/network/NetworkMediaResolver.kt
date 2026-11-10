package com.omniplayer.network

import com.omniplayer.network.model.*

import android.content.Context
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI

sealed interface ResolvedMedia {
    data class Direct(val url: String, val headers: Map<String, String> = emptyMap()) : ResolvedMedia
    data class WebPage(val url: String) : ResolvedMedia
}

object NetworkMediaResolver {
    private const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private val BLOCKED_REGIONS = listOf("欧美", "欧洲")

    suspend fun resolve(
        context: Context,
        site: NetworkSite,
        episode: NetworkEpisode,
        parentTitle: String,
        onChoice: (suspend (List<CloudChoice>) -> CloudChoice?)? = null
    ): ResolvedMedia? = withContext(Dispatchers.IO) {
        if (episode.vipRequired || NetworkCatalog.isVipRequired("${episode.title} ${episode.pageUrl}")) {
            return@withContext null
        }
        val official = runCatching { NetworkCatalog.resolveEpisodeMedia(site, episode) }.getOrDefault("")
        if (official.startsWith("https://", true)) {
            return@withContext ResolvedMedia.Direct(
                official,
                mapOf("User-Agent" to AGENT, "Referer" to episode.pageUrl)
            )
        }
        val selected = NetworkParseSources.selected(context)
        val sources = NetworkParseSources.enabled(context)
            .sortedWith(compareByDescending<NetworkParseSource> { it.id == selected }.thenBy { it.kind.ordinal })
        for (source in sources) {
            when (source.kind) {
                ParseKind.CLOUD -> resolveCloud(context, source, parentTitle, episode, onChoice)
                    ?.let { return@withContext it }

                ParseKind.JSON_API -> runCatching { resolveApi(context, source, parentTitle, episode) }.getOrNull()
                    ?.let { return@withContext it }

                ParseKind.WEB_PAGE -> {
                    val url = source.pageUrl(episode.pageUrl)
                    if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                        extractPublicMedia(url, episode.pageUrl)?.let { return@withContext it }
                    }
                }
            }
        }
        null
    }

    /** 脚本「无损云直链」链路：suggest 搜索 -> 资源库详情 -> 集数匹配 -> 直链或官方播放页。 */
    private suspend fun resolveCloud(
        context: Context,
        source: NetworkParseSource,
        parentTitle: String,
        episode: NetworkEpisode,
        onChoice: (suspend (List<CloudChoice>) -> CloudChoice?)?
    ): ResolvedMedia? {
        val title = parentTitle.ifBlank { episode.title }
        val targetEpisode = NetworkCloudLibrary.currentEpisodeNumber(episode.pageUrl, episode.title)
        val target = NetworkCloudLibrary.findEpisode(title, targetEpisode, onChoice) ?: return null
        NetworkParseSources.select(context, source.id)
        return if (NetworkCloudLibrary.isDirectMedia(target.url)) {
            ResolvedMedia.Direct(target.url, NetworkCloudLibrary.mediaHeaders())
        } else {
            extractPublicMedia(target.url, episode.pageUrl)
        }
    }

    /** Resolve only explicit public media references; never hand a provider page to a browser player. */
    private fun extractPublicMedia(url: String, referer: String): ResolvedMedia.Direct? = runCatching {
        val document = Jsoup.connect(url).userAgent(AGENT)
            .header("Referer", referer)
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .timeout(15_000)
            .get()
        val candidates = buildList {
            document.select("video[src], video source[src], source[src], meta[property=og:video], meta[property=og:video:url]").forEach { node ->
                add(node.absUrl("src").ifBlank { node.absUrl("content") })
            }
            val html = document.html().replace("\\/", "/").replace("&amp;", "&")
            Regex("https?://[^\\s\\\"'<>\\\\]+", RegexOption.IGNORE_CASE).findAll(html).forEach { add(it.value.trimEnd(')', ',', ';')) }
        }
        val media = candidates.firstOrNull { NetworkCloudLibrary.isDirectMedia(it) && !NetworkCatalog.isVipRequired(it) }
            ?: return@runCatching null
        ResolvedMedia.Direct(media, headers(url))
    }.getOrNull()

    private fun resolveApi(context: Context, source: NetworkParseSource, parentTitle: String, episode: NetworkEpisode): ResolvedMedia.Direct? {
        val url = source.apiUrl(parentTitle, episode.title)
        val origin = runCatching { URI(source.endpoint).let { "${it.scheme}://${it.host}/" } }.getOrDefault(source.endpoint)
        val headers = headers(origin)
        val request = Jsoup.connect(url)
            .userAgent(AGENT)
            .header("Referer", origin)
            .ignoreContentType(true)
            .timeout(15_000)
        headers["Cookie"]?.let { request.header("Cookie", it) }
        val body = request.execute().body()
        val media = parseBestMedia(body, parentTitle, episode.title) ?: return null
        NetworkParseSources.select(context, source.id)
        return ResolvedMedia.Direct(media, headers)
    }

    private fun headers(origin: String): Map<String, String> {
        val result = linkedMapOf("User-Agent" to AGENT, "Referer" to origin)
        runCatching { CookieManager.getInstance().getCookie(origin) }.getOrNull()
            ?.takeIf { it.isNotBlank() }?.let { result["Cookie"] = it }
        return result
    }

    internal fun parseBestMedia(body: String, title: String, episode: String): String? {
        val payload = runCatching { JSONObject(body.trim()) }.getOrNull()
            ?: runCatching { JSONArray(body.trim()) }.getOrNull()
            ?: return null
        val target = normalize(title + episode)
        val targetEpisode = episodeNumber(episode)
        var best: String? = null
        var bestScore = 0
        walk(payload) { row ->
            val media = listOf("url", "playUrl", "play_url", "m3u8", "m3u8_url", "hls", "hls_url", "src", "link")
                .map { row.optString(it) }
                .firstOrNull(::isDirectMedia)
                ?: return@walk
            val label = listOf("title", "name", "vod_name", "episode", "episodeName", "episode_name", "part", "remark")
                .joinToString(" ") { row.optString(it) }
            if (BLOCKED_REGIONS.any { label.contains(it) }) return@walk
            val normalized = normalize(label)
            var score = 0
            if (normalized.isNotBlank() && target.isNotBlank()) {
                if (normalized.contains(target) || target.contains(normalized)) score += 60
                score += overlap(normalized, target)
            }
            if (targetEpisode != null) {
                val explicitEpisode = Regex("第\\s*0*$targetEpisode\\s*[集话期回]").containsMatchIn(label)
                if (episodeNumber(label) == targetEpisode || explicitEpisode) score += 40
            }
            if (score > bestScore) {
                bestScore = score
                best = media
            }
        }
        return best?.takeIf { bestScore >= 40 }
    }

    private fun walk(value: Any, visit: (JSONObject) -> Unit) {
        when (value) {
            is JSONArray -> for (index in 0 until value.length()) {
                value.opt(index)?.let { walk(it, visit) }
            }

            is JSONObject -> {
                visit(value)
                value.keys().forEach { key ->
                    when (val child = value.opt(key)) {
                        is JSONObject -> walk(child, visit)
                        is JSONArray -> walk(child, visit)
                    }
                }
            }
        }
    }

    private fun isDirectMedia(value: String): Boolean {
        val clean = value.substringBefore('?').lowercase()
        return (value.startsWith("http://", true) || value.startsWith("https://", true)) &&
            listOf(".mp4", ".m3u8", ".mpd", ".webm", ".mkv", ".ts", ".flv").any(clean::endsWith)
    }

    private fun normalize(value: String): String = value.lowercase().filter { it.isLetterOrDigit() }

    private fun overlap(a: String, b: String): Int {
        if (a.isBlank() || b.isBlank()) return 0
        val chars = a.toSet()
        val hits = chars.count { b.contains(it) }
        return (hits * 10 / maxOf(chars.size, 1)).coerceAtMost(20)
    }

    private fun episodeNumber(value: String): Int? =
        Regex("\\d{1,4}").findAll(value).mapNotNull { it.value.toIntOrNull() }.firstOrNull()
}
