package com.omniplayer

import android.util.Base64
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Reads the site's published addresses before opening its current search page. */
internal object CiliduoPublisher {
    private const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val encodedAddress = Regex("""\bvar\s+spans\s*=\s*['"]([A-Za-z0-9+/=]+)['"]""")

    fun resolvePublishedAddress(
        entryUrl: String,
        fetch: (String) -> String? = ::fetchPage
    ): String? {
        var current = entryUrl
        repeat(2) {
            val page = fetch(current) ?: return current.takeUnless { it == entryUrl }
            val next = nextAddress(current, page) ?: return current.takeUnless { it == entryUrl }
            if (next == current) return current.takeUnless { it == entryUrl }
            current = next
        }
        return current.takeUnless { it == entryUrl }
    }

    internal fun nextAddress(pageUrl: String, html: String): String? {
        val document = Jsoup.parse(html, pageUrl)
        val publishedLink = document.select("a.jump[href]").firstNotNullOfOrNull { link ->
            checkedAddress(pageUrl, link.attr("href"))
        }
        if (publishedLink != null) return publishedLink

        val encoded = encodedAddress.find(html)?.groupValues?.getOrNull(1)
        val decoded = encoded?.let { value ->
            runCatching { String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()
        }
        decoded?.let { checkedAddress(pageUrl, "https://$it") }?.let { return it }

        return document.select("a[href]").firstNotNullOfOrNull { link ->
            val label = link.text().trim()
            if (label.startsWith("https://", true) ||
                label.contains("最新地址") || label.contains("点击进入") || label.contains("访问网站")
            ) checkedAddress(pageUrl, link.attr("href")) else null
        }
    }

    private fun checkedAddress(pageUrl: String, raw: String): String? = runCatching {
        val target = URI(pageUrl).resolve(raw.trim())
        val host = target.host?.lowercase().orEmpty()
        val currentHost = URI(pageUrl).host?.lowercase().orEmpty()
        target.takeIf {
            it.scheme.equals("https", true) &&
                it.userInfo == null &&
                host != currentHost &&
                host.contains('.') &&
                host != "localhost" &&
                !host.matches(Regex("""\d+\.\d+\.\d+\.\d+"""))
        }?.toString()
    }.getOrNull()

    private fun fetchPage(url: String): String? {
        val connection = (URL(url).openConnection() as? HttpURLConnection) ?: return null
        return try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", DESKTOP_USER_AGENT)
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().take(256_000) }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
