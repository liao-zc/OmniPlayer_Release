package com.omniplayer.magnet
import com.omniplayer.core.*
import android.content.Context
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Refresh public discovery endpoints without delaying any magnet start. */
object TrackerDirectory {
    internal val ENDPOINTS = listOf(
        "https://raw.githubusercontent.com/ngosang/trackerslist/master/trackers_best.txt",
        "https://cdn.jsdelivr.net/gh/ngosang/trackerslist@master/trackers_best.txt",
        // Keep IP-based mirrors as fallback when tracker-host DNS fails.
        "https://raw.githubusercontent.com/ngosang/trackerslist/master/trackers_best_ip.txt",
        "https://ngosang.github.io/trackerslist/trackers_best_ip.txt",
        "https://cdn.jsdelivr.net/gh/ngosang/trackerslist@master/trackers_best_ip.txt",
        "https://trackerslist.com/best.txt",
        "https://trackerslist.com/all.txt"
    )
    private const val LIMIT = 48
    private const val SOURCE_KEY = "public-trackers-source"
    internal fun orderedEndpoints(lastSuccessful: String?): List<String> =
        lastSuccessful?.takeIf(ENDPOINTS::contains)?.let { last -> listOf(last) + ENDPOINTS.filterNot { it == last } }
            ?: ENDPOINTS
    internal fun parse(text: String) = text.lineSequence().map { it.trim() }.filter {
        runCatching { val u = URI(it); u.scheme in setOf("udp", "https", "http") && !u.host.isNullOrBlank() && it.length <= 1024 }.getOrDefault(false)
    }.distinct().take(LIMIT).toList()
    fun cached(context: Context): List<String> =
        parse(SettingsStore.prefs(context).getString("public-trackers", "").orEmpty())
    fun refresh(context: Context): List<String> {
        val preferences = SettingsStore.prefs(context)
        val cached = cached(context)
        if (cached.isNotEmpty() && System.currentTimeMillis() - preferences.getLong("public-trackers-at", 0) < 86_400_000) return cached
        for (endpoint in orderedEndpoints(preferences.getString(SOURCE_KEY, null))) {
            val values = runCatching {
                val connection = URL(endpoint).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 5000; connection.readTimeout = 5000
                    check(connection.responseCode == 200)
                    val text = connection.inputStream.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            check(output.size() + count <= 65536)
                            output.write(buffer, 0, count)
                        }
                        output.toString("UTF-8")
                    }
                    parse(text).takeIf { it.isNotEmpty() }
                } finally { connection.disconnect() }
            }.getOrNull()
            if (values != null) {
                preferences.edit().putString("public-trackers", values.joinToString("\n"))
                    .putLong("public-trackers-at", System.currentTimeMillis())
                    .putString(SOURCE_KEY, endpoint).apply()
                return values
            }
        }
        return cached
    }
}
