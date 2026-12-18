package com.omniplayer.movie

import java.net.HttpURLConnection
import java.net.IDN
import java.net.Proxy
import java.net.URL

/** Opens feature HTTP URLs while keeping emulator and local test endpoints off the global proxy. */
object MovieHttpConnection {
    @JvmStatic
    fun open(address: String): HttpURLConnection {
        val url = URL(normalizeAddress(address))
        val host = url.host.trim('[', ']')
        val connection = if (
            host.equals("localhost", ignoreCase = true) || host == "127.0.0.1" || host == "::1"
        ) {
            url.openConnection(Proxy.NO_PROXY)
        } else {
            url.openConnection()
        }
        return connection as HttpURLConnection
    }

    internal fun normalizeAddress(address: String): String {
        val url = URL(address)
        val host = url.host
        if (host.none { it.code > 0x7f }) return address
        val asciiHost = IDN.toASCII(host)
        val prefix = "${url.protocol}://"
        val remainder = url.toExternalForm().removePrefix(prefix)
        val suffix = remainder.removePrefix(url.authority)
        val authority = url.authority.replace(host, asciiHost)
        return prefix + authority + suffix
    }
}
