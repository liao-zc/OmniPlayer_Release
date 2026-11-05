package com.omniplayer.network

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI

data class NetworkVideo(
    val id: String,
    val title: String,
    val url: String,
    val poster: String = "",
    val description: String = "",
    val mediaUrl: String = ""
)

/** Turns a site's public home/search page into native app cards. It does not run site scripts or load ad frames. */
object NetworkCatalog {
    private val browserAgent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    fun fetch(site: NetworkSite, pageUrl: String): List<NetworkVideo> {
        val document = Jsoup.connect(pageUrl).userAgent(browserAgent).timeout(20_000).followRedirects(true)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.5").get()
        return parse(site, pageUrl, document)
    }

    internal fun parse(site: NetworkSite, pageUrl: String, document: org.jsoup.nodes.Document): List<NetworkVideo> {
        val rootHost = registrableHost(site.homepage)
        val found = linkedMapOf<String, NetworkVideo>()
        document.select("script[type=application/ld+json]").forEach { script ->
            runCatching { collectJson(JSONObject(script.data()), rootHost, found) }
            runCatching { collectJson(JSONArray(script.data()), rootHost, found) }
        }
        val cards = document.select("article, [class*=video-card], [class*=video-item], [class*=search-item], [data-video-id], [class*=video-list] li")
        cards.forEach { card -> card.selectFirst("a[href]")?.let { addAnchor(it, card, pageUrl, rootHost, found) } }
        document.select("a[href]").forEach { anchor ->
            if (anchor.selectFirst("img") != null && cards.none { it.selectFirst("a[href]") == anchor }) {
                addAnchor(anchor, anchor, pageUrl, rootHost, found)
            }
        }
        return found.values.filterNot { isRestricted(it.title, it.url) }
    }

    private fun addAnchor(anchor: org.jsoup.nodes.Element, card: org.jsoup.nodes.Element, pageUrl: String, rootHost: String, found: LinkedHashMap<String, NetworkVideo>) {
        val href = anchor.absUrl("href").substringBefore('#')
        if (!isSitePage(href, rootHost) || href.trimEnd('/') == pageUrl.trimEnd('/') || isRestricted(anchor.text(), href)) return
        val image = card.selectFirst("img") ?: anchor.selectFirst("img")
        val title = sequenceOf(
            anchor.attr("title"), anchor.attr("aria-label"), image?.attr("alt").orEmpty(),
            card.selectFirst("h1,h2,h3,h4,[class*=title],[class*=name]")?.text().orEmpty(), anchor.text()
        ).map(String::trim).firstOrNull { it.length >= 2 && !isNavigationText(it) && !isRestricted(it, href) } ?: return
        val poster = sequenceOf(image?.absUrl("src").orEmpty(), image?.absUrl("data-src").orEmpty(), image?.absUrl("data-original").orEmpty())
            .firstOrNull(String::isNotBlank).orEmpty()
        val description = card.selectFirst("p,[class*=desc],[class*=intro]")?.text()?.trim().orEmpty()
            .takeUnless { isRestricted(it, href) }.orEmpty()
        val key = href.substringBefore('?')
        if (found.size < 120) found.putIfAbsent(key, NetworkVideo(key, title.take(160), href, poster, description))
    }

    fun resolvePublicMedia(video: NetworkVideo, @Suppress("UNUSED_PARAMETER") site: NetworkSite): NetworkVideo {
        val document = Jsoup.connect(video.url).userAgent(browserAgent).timeout(20_000).followRedirects(true).get()
        if (isRestricted("", document.location())) return video
        val media = sequenceOf(
            document.selectFirst("video[src]")?.absUrl("src").orEmpty(),
            document.selectFirst("video source[src]")?.absUrl("src").orEmpty(),
            document.selectFirst("meta[property=og:video],meta[name=twitter:player:stream]")?.absUrl("content").orEmpty()
        ).firstOrNull(::isDirectMedia).orEmpty().ifBlank { findStructuredMedia(document) }
        // Public CDN URLs are permitted when explicitly linked from the site's page. No login, token, DRM or signature bypass is attempted.
        return if (media.startsWith("https://") && isDirectMedia(media) && !isRestricted("", media)) video.copy(mediaUrl = media) else video
    }

    internal fun findStructuredMedia(document: org.jsoup.nodes.Document): String =
        document.select("script[type=application/ld+json]").asSequence().mapNotNull { script ->
            runCatching { structuredMedia(JSONObject(script.data())) }.getOrNull()
                ?: runCatching { structuredMedia(JSONArray(script.data())) }.getOrNull()
        }.firstOrNull(String::isNotBlank).orEmpty()

    private fun structuredMedia(value: Any): String = when (value) {
        is JSONArray -> (0 until value.length()).asSequence().mapNotNull { index -> runCatching { structuredMedia(value.get(index)) }.getOrNull() }
            .firstOrNull(String::isNotBlank).orEmpty()
        is JSONObject -> {
            val type = value.optString("@type")
            val contentUrl = absolute(value.optString("contentUrl"))
            if (type.contains("Video", ignoreCase = true) && isDirectMedia(contentUrl)) contentUrl
            else value.keys().asSequence().mapNotNull { key ->
                val child = value.opt(key)
                if (child is JSONObject || child is JSONArray) runCatching { structuredMedia(child!!) }.getOrNull() else null
            }.firstOrNull(String::isNotBlank).orEmpty()
        }
        else -> ""
    }

    private fun collectJson(value: Any, rootHost: String, found: LinkedHashMap<String, NetworkVideo>) {
        when (value) {
            is JSONArray -> for (i in 0 until value.length()) runCatching { collectJson(value.get(i), rootHost, found) }
            is JSONObject -> {
                val type = value.optString("@type")
                val title = value.optString("name").trim()
                val url = absolute(value.optString("url").ifBlank { value.optString("contentUrl") })
                if (title.length >= 2 && url.isNotBlank() && !isRestricted(title, url) && isSitePage(url, rootHost) &&
                    (type.contains("Video", true) || value.has("thumbnailUrl") || value.has("image"))) {
                    val image = when (val raw = value.opt("image")) {
                        is JSONArray -> raw.optString(0)
                        is JSONObject -> raw.optString("url")
                        else -> raw?.toString().orEmpty()
                    }
                    val key = url.substringBefore('?')
                    found.putIfAbsent(key, NetworkVideo(key, title.take(160), url, absolute(image), value.optString("description")))
                }
                value.keys().forEach { key ->
                    val child = value.opt(key)
                    if (child is JSONObject || child is JSONArray) runCatching { collectJson(child!!, rootHost, found) }
                }
            }
        }
    }

    private fun absolute(value: String): String = runCatching { URI(value.trim()).toString() }.getOrDefault("")
    private fun registrableHost(value: String): String {
        val host = runCatching { URI(value).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
        val parts = host.split('.').filter(String::isNotBlank)
        return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host
    }
    private fun isSitePage(url: String, rootHost: String): Boolean {
        if (!url.startsWith("https://", true)) return false
        val host = runCatching { URI(url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
        return host == rootHost || host.endsWith(".$rootHost")
    }
    private fun isDirectMedia(url: String): Boolean {
        if (!url.startsWith("https://", true)) return false
        val clean = url.substringBefore('?').lowercase()
        return listOf(".mp4", ".m4v", ".webm", ".mkv", ".mov", ".avi", ".mpg", ".mpeg", ".ts", ".3gp", ".ogv", ".m3u8")
            .any(clean::endsWith)
    }
    private fun isRestricted(titleOrText: String, url: String): Boolean {
        val combined = "$titleOrText $url".lowercase()
        return listOf("login", "signin", "sign-in", "passport", "登录后", "登录观看", "会员专享", "vip专享", "仅会员", "请登录", "会员登录", "付费观看", "下载app", "下载客户端", "download app", "app download")
            .any(combined::contains)
    }
    private fun isNavigationText(value: String): Boolean = value.length > 90 ||
        value in setOf("首页", "登录", "注册", "下载", "客户端", "会员", "VIP", "首页推荐")
}
