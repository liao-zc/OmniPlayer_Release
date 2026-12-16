package com.omniplayer.live

import com.omniplayer.live.model.*
import com.omniplayer.live.source.IptvM3uParser
import com.omniplayer.live.source.IptvPlaylistPolicy
import com.omniplayer.core.*
import com.omniplayer.core.config.FeatureConfigAdapter
import com.omniplayer.core.config.FeatureConfigStore
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

object IptvStore {
    private const val SOURCE_CONFIG = "features/live/sources.json"
    private const val SOURCE_COLLECTION = "sources"
    private const val PREFS = "iptv-player"
    private const val FAVORITE_ROWS = "favorite-channels"
    private const val WATCH_ROWS = "watch-history"
    private const val OPTIMIZE_CHANNEL_LIST_KEY = "optimize-channel-list-on-refresh"
    private const val PLAYLIST_CACHE_PREFIX = "playlist-cache-"
    private const val MAX_CHANNELS = 50_000
    @Volatile private var legacyPlaylistXmlMigrated = false

    @Synchronized
    private fun ensureLegacyPlaylistCacheMigrated(context: Context) {
        if (!legacyPlaylistXmlMigrated) legacyPlaylistXmlMigrated = migrateLegacyPlaylistCacheXml(context)
    }

    fun isValidChannel(channel: IptvChannel): Boolean = IptvPlaylistPolicy.isValidChannel(channel)

    fun needsInitialPlaylistRefresh(
        channels: List<IptvChannel>,
        optimizeChannelList: Boolean = true
    ): Boolean = IptvPlaylistPolicy.needsInitialRefresh(channels, optimizeChannelList)

    fun watchHistory(context: Context): List<IptvWatch> { ensureLegacyPlaylistCacheMigrated(context); return runCatching {
        val rows = JSONArray(context.getSharedPreferences(PREFS, 0).getString(WATCH_ROWS, "[]"))
        buildList { for (i in 0 until rows.length()) rows.optJSONObject(i)?.let { row ->
            val channel = row.toChannel()
            if (channel.url.startsWith("http://") || channel.url.startsWith("https://")) add(IptvWatch(channel, row.optLong("watchedAt")))
        } }.sortedByDescending { it.watchedAt }.distinctBy { it.channel.id }
    }.getOrDefault(emptyList()) }

    fun recordWatch(context: Context, channel: IptvChannel) {
        ensureLegacyPlaylistCacheMigrated(context)
        val rows = (watchHistory(context).filterNot { it.channel.id == channel.id } + IptvWatch(channel, System.currentTimeMillis()))
            .sortedByDescending { it.watchedAt }.take(100)
        val json = JSONArray(); rows.forEach { json.put(it.channel.toJson().put("watchedAt", it.watchedAt)) }
        context.getSharedPreferences(PREFS, 0).edit().putString(WATCH_ROWS, json.toString()).apply()
    }

    fun removeWatchHistory(context: Context, ids: Set<String>) {
        ensureLegacyPlaylistCacheMigrated(context)
        val rows = JSONArray(); watchHistory(context).filterNot { it.channel.id in ids }.forEach { rows.put(it.channel.toJson().put("watchedAt", it.watchedAt)) }
        context.getSharedPreferences(PREFS, 0).edit().putString(WATCH_ROWS, rows.toString()).apply()
    }

    fun sources(context: Context): List<IptvSource> {
        ensureLegacyPlaylistCacheMigrated(context)
        val prefs = context.getSharedPreferences(PREFS, 0)
        val bundled = bundledSources(context, prefs.getBoolean(OPTIMIZE_CHANNEL_LIST_KEY, true))
        val rows = runCatching { JSONArray(prefs.getString("sources", "[]")) }.getOrDefault(JSONArray())
        val legacyOptimize = prefs.getBoolean(OPTIMIZE_CHANNEL_LIST_KEY, true)
        val needsOptimizationMigration = (0 until rows.length()).any {
            rows.optJSONObject(it)?.has(SOURCE_OPTIMIZE_CHANNEL_LIST_KEY) == false
        }
        val saved = FeatureConfigStore.loadSaved(context, PREFS, "sources", sourceAdapter(legacyOptimize)).orEmpty()
        if (!prefs.getBoolean("default-sources-v2-migrated", false)) {
            val migrated = (saved + bundled)
                .distinctBy { it.url.trim().lowercase() }
            val initialSelected = FeatureConfigStore.readObject(context, SOURCE_CONFIG)
                .optString("initialSelectedName", bundled.firstOrNull()?.name.orEmpty())
            val selectedName = bundled.firstOrNull { it.name.equals(initialSelected, true) }?.name
                ?: bundled.firstOrNull()?.name.orEmpty()
            val editor = prefs.edit().putBoolean("default-sources-v2-migrated", true).putString("selected-source", selectedName)
            if (saved.isNotEmpty()) {
                FeatureConfigStore.save(context, PREFS, "sources", migrated, sourceAdapter(legacyOptimize))
            }
            editor.apply()
            return migrated
        }
        if (needsOptimizationMigration && saved.isNotEmpty()) saveSources(context, saved)
        return saved.ifEmpty { bundled }
    }

    fun saveSources(context: Context, sources: List<IptvSource>) {
        val validSources = sources.filter { source ->
            val url = source.url.trim()
            source.name.isNotBlank() && (url.startsWith("https://", true) || url.startsWith("http://", true) || url.startsWith("file:", true) || (!url.contains("://") && java.io.File(url).isFile))
        }.map { it.copy(name = it.name.trim(), url = it.url.trim()) }
        FeatureConfigStore.save(context, PREFS, "sources", validSources, sourceAdapter())
        val retainedSnapshots = validSources.mapTo(HashSet()) { subscriptionSnapshotFile(context, it.url).name }
        subscriptionSnapshotDirectory(context).listFiles()
            ?.filter { it.extension == "m3u" && it.name !in retainedSnapshots }
            ?.forEach { it.delete() }
    }

    fun selectedSource(context: Context): String? { ensureLegacyPlaylistCacheMigrated(context); return context.getSharedPreferences(PREFS, 0).getString("selected-source", null) }
    fun selectSource(context: Context, name: String) { ensureLegacyPlaylistCacheMigrated(context); context.getSharedPreferences(PREFS, 0).edit().putString("selected-source", name).apply() }

    fun optimizeChannelListOnRefresh(context: Context): Boolean =
        context.getSharedPreferences(PREFS, 0).getBoolean(OPTIMIZE_CHANNEL_LIST_KEY, true)

    fun setOptimizeChannelListOnRefresh(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean(OPTIMIZE_CHANNEL_LIST_KEY, enabled).apply()
    }

    private const val SOURCE_OPTIMIZE_CHANNEL_LIST_KEY = "optimizeChannelList"

    private fun bundledSources(context: Context, optimizeChannelList: Boolean): List<IptvSource> =
        FeatureConfigStore.loadBundled(context, SOURCE_CONFIG, SOURCE_COLLECTION, sourceAdapter(optimizeChannelList))

    private fun sourceAdapter(defaultOptimize: Boolean = true) = object : FeatureConfigAdapter<IptvSource> {
        override fun decode(row: JSONObject): IptvSource? {
            val source = IptvSource(
                row.optString("name"), row.optString("url"),
                row.optBoolean(SOURCE_OPTIMIZE_CHANNEL_LIST_KEY, defaultOptimize)
            )
            return source.takeIf { it.name.isNotBlank() && it.url.isNotBlank() }
        }

        override fun encode(value: IptvSource): JSONObject = JSONObject()
            .put("name", value.name.trim()).put("url", value.url.trim())
            .put(SOURCE_OPTIMIZE_CHANNEL_LIST_KEY, value.optimizeChannelList)
    }

    private fun legacySubscriptionSnapshotDirectory(context: Context) =
        java.io.File(context.filesDir, "iptv-subscriptions")

    private fun subscriptionSnapshotDirectory(context: Context) =
        java.io.File(FeatureDownloadDirectories.cachePath(context, "live"), "iptv-subscriptions")

    private fun subscriptionSnapshotFile(context: Context, url: String): java.io.File =
        java.io.File(subscriptionSnapshotDirectory(context), playlistCacheKey(url) + ".m3u")

    private fun migrateLegacyCacheFiles(context: Context) {
        val cacheRoot = FeatureDownloadDirectories.cachePath(context, "live")
        listOf("iptv-subscriptions", "iptv-playlists").forEach { folder ->
            val old = java.io.File(context.filesDir, folder)
            val target = java.io.File(cacheRoot, folder)
            if (old.exists()) runCatching { SettingsStore.relocateDirectory(old, target) }
        }
    }

    /** Store the complete downloaded playlist before parsing or probing any channel. */
    @Synchronized
    fun cacheSubscriptionSnapshot(context: Context, url: String, body: String) {
        require(url.isNotBlank()) { "订阅地址为空" }
        migrateLegacyCacheFiles(context)
        val target = subscriptionSnapshotFile(context, url)
        target.parentFile?.mkdirs()
        val temporary = java.io.File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
        try {
            temporary.writeText(body, Charsets.UTF_8)
            if (!temporary.renameTo(target)) temporary.copyTo(target, overwrite = true)
        } finally {
            temporary.delete()
        }
    }

    fun cachedSubscriptionSnapshot(context: Context, url: String): String? {
        migrateLegacyCacheFiles(context)
        val current = subscriptionSnapshotFile(context, url)
        val legacy = java.io.File(legacySubscriptionSnapshotDirectory(context), current.name)
        return (if (current.isFile) current else legacy.takeIf { it.isFile })
            ?.readText(Charsets.UTF_8)
    }


    private fun playlistCacheKey(url: String): String = PLAYLIST_CACHE_PREFIX + MessageDigest.getInstance("SHA-256")
        .digest(url.trim().toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }

    private fun legacyPlaylistCacheFile(context: Context, name: String) =
        java.io.File(java.io.File(context.filesDir, "iptv-playlists"), name)

    private fun playlistCacheFile(context: Context, url: String): java.io.File =
        java.io.File(java.io.File(FeatureDownloadDirectories.cachePath(context, "live"), "iptv-playlists"), playlistCacheKey(url) + ".json")

    /** Move old large SharedPreferences playlist strings before Android parses that XML into memory. */
    @Synchronized
    fun migrateLegacyPlaylistCacheXml(context: Context): Boolean = migrateLegacyPlaylistCacheXml(
        context, java.io.File(context.applicationInfo.dataDir, "shared_prefs/$PREFS.xml")
    )

    @Synchronized
    fun migrateLegacyPlaylistCacheXml(context: Context, preferenceFile: java.io.File): Boolean {
        if (!preferenceFile.isFile || preferenceFile.length() == 0L) return true
        val temporary = java.io.File(preferenceFile.parentFile, preferenceFile.name + ".iptv-migration")
        var migrated = 0
        try {
            val parser = android.util.Xml.newPullParser()
            preferenceFile.inputStream().buffered().use { input ->
                parser.setInput(input, "UTF-8")
                temporary.outputStream().buffered().use { output ->
                    val serializer = android.util.Xml.newSerializer()
                    serializer.setOutput(output, "UTF-8")
                    serializer.startDocument("UTF-8", true)
                    var event = parser.eventType
                    while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                        when (event) {
                            org.xmlpull.v1.XmlPullParser.START_TAG -> {
                                val name = parser.name
                                val key = parser.getAttributeValue(null, "name").orEmpty()
                                if (name == "string" && key.startsWith(PLAYLIST_CACHE_PREFIX)) {
                                    val value = parser.nextText()
                                    val destination = java.io.File(java.io.File(FeatureDownloadDirectories.cachePath(context, "live"), "iptv-playlists"), "$key.json")
                                    destination.parentFile?.mkdirs()
                                    val staged = java.io.File(destination.parentFile, destination.name + ".tmp")
                                    staged.writeText(value, Charsets.UTF_8)
                                    if (!staged.renameTo(destination)) staged.copyTo(destination, overwrite = true)
                                    migrated++
                                } else {
                                    serializer.startTag(null, name)
                                    for (i in 0 until parser.attributeCount) serializer.attribute(null, parser.getAttributeName(i), parser.getAttributeValue(i))
                                }
                            }
                            org.xmlpull.v1.XmlPullParser.END_TAG -> serializer.endTag(null, parser.name)
                            org.xmlpull.v1.XmlPullParser.TEXT -> serializer.text(parser.text)
                        }
                        event = parser.next()
                    }
                    serializer.endDocument()
                    serializer.flush()
                }
            }
            if (migrated > 0) {
                val backup = java.io.File(preferenceFile.parentFile, preferenceFile.name + ".iptv-old")
                if (!preferenceFile.renameTo(backup)) throw java.io.IOException("Cannot stage old IPTV preferences")
                if (!temporary.renameTo(preferenceFile)) {
                    backup.renameTo(preferenceFile)
                    throw java.io.IOException("Cannot replace old IPTV preferences")
                }
                backup.delete()
            } else temporary.delete()
            return true
        } catch (error: Exception) {
            temporary.delete()
            android.util.Log.e("OmniPlayer", "Legacy IPTV playlist migration failed", error)
            return false
        }
    }

    fun cachedPlaylist(context: Context, url: String): List<IptvChannel> { ensureLegacyPlaylistCacheMigrated(context); return runCatching {
        val key = playlistCacheKey(url)
        val cacheFile = playlistCacheFile(context, url)
        migrateLegacyCacheFiles(context)
        val legacyCacheFile = legacyPlaylistCacheFile(context, cacheFile.name)
        val diskJson = when {
            cacheFile.isFile -> cacheFile.readText(Charsets.UTF_8)
            legacyCacheFile.isFile -> legacyCacheFile.readText(Charsets.UTF_8)
            else -> null
        }
        val prefs = context.getSharedPreferences(PREFS, 0)
        val legacyJson = if (diskJson == null) prefs.getString(key, "[]") else null
        val rows = JSONArray(diskJson ?: legacyJson ?: "[]")
        // One-time migration of older builds which stored potentially huge M3U
        // JSON arrays in SharedPreferences (loaded synchronously at app startup).
        if (diskJson == null && legacyJson != null && rows.length() > 0) {
            cacheFile.parentFile?.mkdirs()
            val temporary = java.io.File(cacheFile.parentFile, cacheFile.name + ".tmp")
            temporary.writeText(rows.toString(), Charsets.UTF_8)
            if (!temporary.renameTo(cacheFile)) temporary.copyTo(cacheFile, overwrite = true)
            prefs.edit().remove(key).apply()
        }
        buildList { for (i in 0 until rows.length()) rows.optJSONObject(i)?.let { add(it.toChannel()) } }.distinctBy { it.id }
    }.getOrDefault(emptyList()) }

    @Synchronized
    fun savePlaylist(context: Context, url: String, channels: List<IptvChannel>) {
        ensureLegacyPlaylistCacheMigrated(context)
        if (url.isBlank()) return
        migrateLegacyCacheFiles(context)
        val rows = JSONArray()
        channels.forEach { rows.put(it.toJson()) }
        val target = playlistCacheFile(context, url)
        target.parentFile?.mkdirs()
        val temporary = java.io.File(target.parentFile, target.name + ".tmp")
        temporary.writeText(rows.toString(), Charsets.UTF_8)
        if (!temporary.renameTo(target)) temporary.copyTo(target, overwrite = true)
        context.getSharedPreferences(PREFS, 0).edit().remove(playlistCacheKey(url)).apply()
    }
    fun savePlaylistRefresh(context: Context, url: String, timestamp: Long) {
        context.getSharedPreferences(PREFS, 0).edit().putLong("playlist-refresh-${playlistCacheKey(url)}", timestamp).apply()
    }

    fun savePlaylistEpgUrl(context: Context, url: String, epgUrl: String) {
        context.getSharedPreferences(PREFS, 0).edit()
            .putString("playlist-epg-${playlistCacheKey(url)}", epgUrl.trim()).apply()
    }

    fun playlistEpgUrl(context: Context, url: String): String =
        context.getSharedPreferences(PREFS, 0).getString("playlist-epg-${playlistCacheKey(url)}", "").orEmpty()
    fun playlistRefresh(context: Context, url: String): Long =
        context.getSharedPreferences(PREFS, 0).getLong("playlist-refresh-${playlistCacheKey(url)}", 0L)
    fun favoriteChannels(context: Context): List<IptvChannel> { ensureLegacyPlaylistCacheMigrated(context); return runCatching {
        val rows = JSONArray(context.getSharedPreferences(PREFS, 0).getString(FAVORITE_ROWS, "[]"))
        buildList { for (i in 0 until rows.length()) rows.optJSONObject(i)?.let { row ->
            val url = row.optString("url")
            if (url.startsWith("http://") || url.startsWith("https://")) add(row.toChannel())
        } }.distinctBy { it.id }
    }.getOrDefault(emptyList()) }

    fun favorites(context: Context): Set<String> { ensureLegacyPlaylistCacheMigrated(context); return runCatching {
        val a = JSONArray(context.getSharedPreferences(PREFS, 0).getString("favorites", "[]"))
        ((0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } + favoriteChannels(context).map { it.id }).toSet()
    }.getOrDefault(emptySet()) }

    fun migrateKnownFavorites(context: Context, channels: List<IptvChannel>) {
        ensureLegacyPlaylistCacheMigrated(context)
        val prefs = context.getSharedPreferences(PREFS, 0)
        val existing = favoriteChannels(context).toMutableList()
        val storedIds = JSONArray(prefs.getString("favorites", "[]"))
        val oldIds = (0 until storedIds.length()).mapNotNull { storedIds.optString(it).takeIf(String::isNotBlank) }.toMutableSet()
        oldIds.removeAll(existing.map { it.id }.toSet())
        val found = channels.filter { it.legacyId.isNotBlank() && it.legacyId in oldIds && existing.none { saved -> saved.id == it.id } }
        if (found.isNotEmpty()) {
            existing.addAll(found); oldIds.removeAll(found.map { it.legacyId }.toSet())
            val rows = JSONArray(); existing.forEach { rows.put(it.toJson()) }
            val ids = JSONArray(); (oldIds + existing.map { it.id }).distinct().forEach(ids::put)
            prefs.edit().putString(FAVORITE_ROWS, rows.toString()).putString("favorites", ids.toString()).apply()
        }
    }

    fun setFavorite(context: Context, channel: IptvChannel, favorite: Boolean) {
        ensureLegacyPlaylistCacheMigrated(context)
        val prefs = context.getSharedPreferences(PREFS, 0)
        val channels = favoriteChannels(context).toMutableList()
        channels.removeAll { it.id == channel.id }
        if (favorite) channels.add(channel)
        val storedIds = JSONArray(prefs.getString("favorites", "[]"))
        val oldIds = (0 until storedIds.length()).mapNotNull { storedIds.optString(it).takeIf(String::isNotBlank) }.toMutableSet()
        oldIds.removeAll(favoriteChannels(context).map { it.id }.toSet())
        oldIds.remove(channel.legacyId)
        val rows = JSONArray(); channels.forEach { rows.put(it.toJson()) }
        val ids = JSONArray(); (oldIds + channels.map { it.id }).distinct().forEach(ids::put)
        prefs.edit().putString(FAVORITE_ROWS, rows.toString()).putString("favorites", ids.toString()).apply()
    }

    fun parseM3u(
        text: String,
        @Suppress("UNUSED_PARAMETER") sourceName: String,
        includeDisabledAlternatives: Boolean = true
    ): List<IptvChannel> = IptvM3uParser.parse(text, includeDisabledAlternatives)

    private fun IptvChannel.toJson() = JSONObject()
        .put("id", id)
        .put("legacyId", legacyId)
        .put("name", name)
        .put("url", url)
        .put("group", group)
        .put("logo", logo)
        .put("streamMimeType", streamMimeType)
        .put("hasVideo", hasVideo?.let { it } ?: JSONObject.NULL)
        .put("hasAudio", hasAudio?.let { it } ?: JSONObject.NULL)
        .put("playbackVerified", playbackVerified)
        .put("networkMediaConfirmed", networkMediaConfirmed)
        .put("connectionTimeMs", connectionTimeMs ?: JSONObject.NULL)
        .put("alternateStreams", JSONArray().also { rows ->
            alternateStreams.forEach { alternative ->
                rows.put(JSONObject()
                    .put("url", alternative.url)
                    .put("mimeType", alternative.mimeType)
                    .put("connectionTimeMs", alternative.connectionTimeMs ?: JSONObject.NULL))
            }
        })

    private fun JSONObject.toChannel(): IptvChannel {
        val name = optString("name")
        val url = optString("url")
        return IptvChannel(
            name,
            url,
            optString("group", "其他"),
            optString("logo"),
            optString("id").ifBlank { IptvChannelIdentity.stableId("", name, url) },
            optString("legacyId"),
            optString("streamMimeType"),
            optBoolean("hasVideo").takeIf { has("hasVideo") && !isNull("hasVideo") },
            optBoolean("hasAudio").takeIf { has("hasAudio") && !isNull("hasAudio") },
            optBoolean("playbackVerified", false),
            optBoolean("networkMediaConfirmed", false),
            alternateStreams = optJSONArray("alternateStreams")?.let { rows ->
                buildList {
                    for (index in 0 until rows.length()) {
                        rows.optJSONObject(index)?.let { alternative ->
                            val alternateUrl = alternative.optString("url")
                            if (alternateUrl.isNotBlank()) {
                                add(IptvStreamAlternative(
                                    alternateUrl,
                                    alternative.optString("mimeType"),
                                    alternative.optLong("connectionTimeMs").takeIf { alternative.has("connectionTimeMs") && !alternative.isNull("connectionTimeMs") }
                                ))
                            }
                        }
                    }
                }
            }.orEmpty(),
            connectionTimeMs = optLong("connectionTimeMs").takeIf { has("connectionTimeMs") && !isNull("connectionTimeMs") }
        )
    }
}
