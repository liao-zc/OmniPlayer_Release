package com.omniplayer.magnet

import android.content.Context
import com.omniplayer.core.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Refresh each public tracker directory independently. */
object TrackerDirectory {
    internal data class Source(val id: String, val asset: String, val endpoints: List<String>)

    internal val sources = listOf(
        Source("trackerslist", "trackerslist-all.txt", listOf(
            "https://cf.trackerslist.com/all.txt",
            "https://trackerslist.com/all.txt"
        )),
        Source("ngosang", "ngosang-trackers-all.txt", listOf(
            "https://cdn.jsdelivr.net/gh/ngosang/trackerslist/trackers_all.txt",
            "https://raw.githubusercontent.com/ngosang/trackerslist/master/trackers_all.txt"
        )),
        Source("adysec", "adysec-trackers-all.txt", listOf(
            "https://tracker.adysec.com/trackers_all.txt",
            "https://raw.githubusercontent.com/adysec/tracker/main/trackers_all.txt",
            "https://cdn.jsdelivr.net/gh/adysec/tracker@main/trackers_all.txt"
        ))
    )
    private const val MAX_LIST_BYTES = 512 * 1024

    internal fun parse(text: String): List<String> = text.lineSequence().map(String::trim).filter {
        it.length <= 1024 && runCatching {
            val uri = URI(it)
            uri.scheme in setOf("udp", "https", "http") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }.distinct().toList()

    fun localList(context: Context): List<String> = sources.flatMap { localList(context, it) }.distinct()

    private fun localList(context: Context, source: Source): List<String> {
        val preferences = MagnetSettingsStore.prefs(context)
        val cached = parse(preferences.getString("public-trackers-${source.id}", "").orEmpty())
        if (cached.isNotEmpty()) return cached
        val bundled = runCatching {
            context.assets.open("trackers/${source.asset}").bufferedReader().use { parse(it.readText()) }
        }.getOrDefault(emptyList())
        val legacySource = preferences.getString("public-trackers-source", "").orEmpty()
        if (legacySource !in source.endpoints && !(source.id == "adysec" && legacySource.contains("/adysec/"))) {
            return bundled
        }
        return (parse(preferences.getString("public-trackers", "").orEmpty()) + bundled).distinct()
    }

    suspend fun refresh(context: Context): List<String> = coroutineScope {
        sources.map { source ->
            async(Dispatchers.IO) {
                for (endpoint in source.endpoints) {
                    val trackers = fetch(endpoint)
                    if (trackers.isNotEmpty()) {
                        MagnetSettingsStore.prefs(context).edit()
                            .putString("public-trackers-${source.id}", trackers.joinToString("\n"))
                            .apply()
                        return@async trackers
                    }
                }
                localList(context, source)
            }
        }.awaitAll().flatten().distinct()
    }

    private fun fetch(endpoint: String): List<String> = runCatching {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            if (connection.responseCode != 200) return emptyList()
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= MAX_LIST_BYTES)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            parse(String(bytes, Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(emptyList())
}
