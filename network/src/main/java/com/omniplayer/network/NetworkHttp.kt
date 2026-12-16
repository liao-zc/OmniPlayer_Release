package com.omniplayer.network

import org.jsoup.Connection
import org.jsoup.Jsoup
import android.webkit.CookieManager

/** Shared HTTP entry point; explicit proxy routing is enabled only by acceptance tests. */
internal object NetworkHttp {
    fun connect(url: String): Connection {
        val connection = Jsoup.connect(url)
        cookieHeader(url).takeIf(String::isNotBlank)?.let { connection.header("Cookie", it) }
        val proxyPort = System.getProperty("omni.search.testProxyPort")?.toIntOrNull()
        if (proxyPort != null && proxyPort in 1..65535) {
            connection.proxy("127.0.0.1", proxyPort)
        }
        return connection
    }

    /** Reuse the site's WebView session for requests covered by those cookies. */
    internal fun cookieHeader(url: String): String = runCatching {
        CookieManager.getInstance().getCookie(url).orEmpty()
    }.getOrDefault("")
}
