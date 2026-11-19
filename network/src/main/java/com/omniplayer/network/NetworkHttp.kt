package com.omniplayer.network

import org.jsoup.Connection
import org.jsoup.Jsoup

/** Shared HTTP entry point; explicit proxy routing is enabled only by acceptance tests. */
internal object NetworkHttp {
    fun connect(url: String): Connection {
        val connection = Jsoup.connect(url)
        val proxyPort = System.getProperty("omni.search.testProxyPort")?.toIntOrNull()
        if (proxyPort != null && proxyPort in 1..65535) {
            connection.proxy("127.0.0.1", proxyPort)
        }
        return connection
    }
}
