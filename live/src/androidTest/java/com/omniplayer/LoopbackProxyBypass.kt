package com.omniplayer

import java.io.Closeable
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** Keeps emulator-level HTTP proxies from intercepting in-process loopback fixtures. */
internal fun bypassLoopbackHttpProxy(): Closeable {
    val previous = ProxySelector.getDefault()
    ProxySelector.setDefault(object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> =
            if (uri.host.equals("localhost", ignoreCase = true) || uri.host == "127.0.0.1" || uri.host == "::1") {
                listOf(Proxy.NO_PROXY)
            } else {
                previous?.select(uri) ?: listOf(Proxy.NO_PROXY)
            }

        override fun connectFailed(uri: URI, address: SocketAddress, failure: java.io.IOException) {
            previous?.connectFailed(uri, address, failure)
        }
    })
    return Closeable { ProxySelector.setDefault(previous) }
}
