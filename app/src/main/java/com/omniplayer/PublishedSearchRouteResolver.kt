package com.omniplayer

import android.util.Base64
import com.omniplayer.core.media.MediaHttpTimeouts
import com.omniplayer.magnet.SearchProviderProfile
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Resolves HTTPS destinations published by a source landing page. */
internal object PublishedSearchRouteResolver {
    private const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun resolve(
        entryUrl: String,
        profile: SearchProviderProfile,
        fetch: (String) -> String? = { url -> fetchPage(url, profile.desktopUserAgent) }
    ): String? {
        if (!profile.resolvePublishedRoute) return null
        var current = entryUrl
        repeat(5) {
            val page = fetch(current) ?: return current.takeUnless { it == entryUrl }
            val next = nextAddress(current, page, profile.intermediateHosts, profile.encodedAddressVariable)
                ?: return current.takeUnless { it == entryUrl }
            if (next == current) return current.takeUnless { it == entryUrl }
            current = next
            val host = URI(current).host.orEmpty().lowercase().removePrefix("www.")
            if (host !in profile.intermediateHosts) return current
        }
        return current.takeUnless { it == entryUrl }
    }

    internal fun nextAddress(
        pageUrl: String,
        html: String,
        intermediateHosts: Set<String> = emptySet(),
        encodedAddressVariable: String = ""
    ): String? {
        val document = Jsoup.parse(html, pageUrl)
        document.select("a[href]").firstNotNullOfOrNull { link ->
            val target = checkedAddress(pageUrl, link.attr("href")) ?: return@firstNotNullOfOrNull null
            val targetHost = runCatching { URI(target).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
            val labelHost = runCatching { URI(link.text().trim()).host.orEmpty().lowercase().removePrefix("www.") }
                .getOrDefault("")
            target.takeIf { labelHost == targetHost || targetHost in intermediateHosts }
        }?.let { return it }

        if (encodedAddressVariable.isNotBlank()) {
            val encoded = Regex("\\bvar\\s+${Regex.escape(encodedAddressVariable)}\\s*=\\s*['\"]([A-Za-z0-9+/=]+)['\"]")
                .find(html)?.groupValues?.getOrNull(1)
            val decoded = encoded?.let { value ->
                runCatching { String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8) }.getOrNull()
            }
            decoded?.let { checkedAddress(pageUrl, "https://$it") }?.let { return it }
        }

        return document.select("a[href]").firstNotNullOfOrNull { link ->
            val target = checkedAddress(pageUrl, link.attr("href")) ?: return@firstNotNullOfOrNull null
            val targetHost = runCatching { URI(target).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
            val labelHost = runCatching { URI(link.text().trim()).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
            target.takeIf { labelHost == targetHost }
        }
    }

    private fun checkedAddress(pageUrl: String, raw: String): String? = runCatching {
        val target = URI(pageUrl).resolve(raw.trim())
        val host = target.host?.lowercase().orEmpty()
        val currentHost = URI(pageUrl).host?.lowercase().orEmpty()
        val isIpAddress = host.matches(Regex("""\d+\.\d+\.\d+\.\d+"""))
        target.takeIf {
            it.scheme.equals("https", true) && it.userInfo == null && host != currentHost &&
                host.contains('.') && host != "localhost" && !isIpAddress
        }?.toString()
    }.getOrNull()

    private fun fetchPage(url: String, desktopUserAgent: Boolean): String? {
        val connection = URL(url).openConnection() as? HttpURLConnection ?: return null
        return try {
            connection.connectTimeout = MediaHttpTimeouts.CONNECT_TIMEOUT_MS
            connection.readTimeout = MediaHttpTimeouts.READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            if (desktopUserAgent) connection.setRequestProperty("User-Agent", DESKTOP_USER_AGENT)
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
