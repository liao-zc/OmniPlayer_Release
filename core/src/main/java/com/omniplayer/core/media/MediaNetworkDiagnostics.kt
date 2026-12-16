package com.omniplayer.core.media

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import java.net.URI

/** Logs media network route and timing without recording signed URL query values. */
object MediaNetworkDiagnostics {
    fun host(url: String): String = runCatching { URI(url).host.orEmpty() }.getOrDefault("")

    fun route(context: Context): String {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "unknown"
        val network = manager.activeNetwork ?: return "offline"
        val capabilities = manager.getNetworkCapabilities(network) ?: return "unknown"
        val transports = buildList {
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("wifi")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("cellular")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ethernet")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("vpn")
        }.ifEmpty { listOf("other") }
        val validated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return "${transports.joinToString("+")},validated=$validated,metered=$metered"
    }

    fun logStart(context: Context, kind: String, url: String, offsetBytes: Long = 0L) {
        Log.i(TAG, "start kind=$kind host=${host(url)} route=${route(context)} resumeBytes=$offsetBytes")
    }

    fun logResponse(context: Context, kind: String, url: String, status: Int, elapsedMs: Long) {
        Log.i(TAG, "response kind=$kind host=${host(url)} route=${route(context)} status=$status headersMs=$elapsedMs")
    }

    fun logProgress(context: Context, kind: String, url: String, bytesPerSecond: Long, windowBytes: Long) {
        Log.i(TAG, "progress kind=$kind host=${host(url)} route=${route(context)} bytesPerSecond=$bytesPerSecond windowBytes=$windowBytes")
    }

    fun logComplete(context: Context, kind: String, url: String, bytes: Long, elapsedMs: Long) {
        Log.i(TAG, "complete kind=$kind host=${host(url)} route=${route(context)} bytes=$bytes elapsedMs=$elapsedMs")
    }

    fun logFailure(context: Context, kind: String, url: String, error: Throwable, attempt: Int? = null) {
        val causes = generateSequence(error) { it.cause }
            .take(4)
            .joinToString(",") { it.javaClass.simpleName }
        val responseCode = Regex("HTTP (\\d{3})").find(error.message.orEmpty())?.groupValues?.getOrNull(1)
        Log.w(TAG, "failure kind=$kind host=${host(url)} route=${route(context)} attempt=${attempt ?: "none"} status=${responseCode ?: "none"} causes=$causes")
    }

    private const val TAG = "MediaNetwork"
}
