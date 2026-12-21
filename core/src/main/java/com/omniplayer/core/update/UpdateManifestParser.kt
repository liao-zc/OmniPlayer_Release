package com.omniplayer.core

import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Parses GitHub Releases API responses and the API-independent manifest fallback. */
internal object UpdateManifestParser {
    private data class ApkCandidate(val key: String, val url: String, val sha256: String?, val sizeBytes: Long)

    fun parseManifest(raw: String, supportedAbis: List<String>): AppUpdater.Release? = runCatching {
        val json = JSONObject(raw)
        val version = json.optString("version").takeIf(::isVersion) ?: return null
        val pageUrl = trustedGithubUrl(json.optString("releaseUrl")) ?: return null
        val assets = json.optJSONArray("assets") ?: return null
        val candidates = (0 until assets.length()).mapNotNull { index ->
            val item = assets.optJSONObject(index) ?: return@mapNotNull null
            val abi = item.optString("abi")
            val url = trustedGithubUrl(item.optString("url")) ?: return@mapNotNull null
            if (!item.optString("name").endsWith(".apk", ignoreCase = true)) return@mapNotNull null
            ApkCandidate(abi, url, item.optString("sha256").takeIf(UpdateTransferPolicy::isSha256), item.optLong("size", 0L).coerceAtLeast(0L))
        }
        val selected = supportedAbis.firstNotNullOfOrNull { abi -> candidates.firstOrNull { it.key == abi } }
            ?: candidates.firstOrNull { it.key == "universal" }
            ?: return null
        AppUpdater.Release(version, selected.url, pageUrl, json.optString("notes").trim(), selected.sha256, selected.sizeBytes)
    }.getOrNull()

    fun parseReleaseApi(raw: String, supportedAbis: List<String>): AppUpdater.Release? = runCatching {
        val json = JSONObject(raw)
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
        val version = json.optString("tag_name").removePrefix("v").takeIf(::isVersion) ?: return null
        val pageUrl = trustedGithubUrl(json.optString("html_url")) ?: return null
        val assets = json.optJSONArray("assets") ?: return null
        val apkPrefix = "OmniPlayer-$version-"
        val apks = (0 until assets.length()).mapNotNull { index ->
            val item = assets.optJSONObject(index) ?: return@mapNotNull null
            val name = item.optString("name")
            if (!name.startsWith(apkPrefix, ignoreCase = true) || !name.endsWith(".apk", ignoreCase = true)) return@mapNotNull null
            val url = trustedGithubUrl(item.optString("browser_download_url")) ?: return@mapNotNull null
            ApkCandidate(name, url, item.optString("digest").removePrefix("sha256:")
                .takeIf(UpdateTransferPolicy::isSha256), item.optLong("size", 0L).coerceAtLeast(0L))
        }
        val selected = supportedAbis.firstNotNullOfOrNull { abi ->
            apks.firstOrNull { it.key.equals("$apkPrefix$abi.apk", ignoreCase = true) }
        } ?: apks.firstOrNull { it.key.equals("${apkPrefix}universal.apk", ignoreCase = true) }
            ?: return null
        AppUpdater.Release(version, selected.url, pageUrl, json.optString("body").trim(), selected.sha256, selected.sizeBytes)
    }.getOrNull()

    fun isCacheFresh(fetchedAt: Long, now: Long, maxAgeMillis: Long): Boolean =
        fetchedAt > 0L && now >= fetchedAt && now - fetchedAt < maxAgeMillis

    fun isRateLimited(status: Int, remaining: String?, retryAfter: String?, body: String): Boolean {
        if (status == 429) return true
        if (status != 403) return false
        return remaining == "0" || !retryAfter.isNullOrBlank() || body.contains("rate limit", ignoreCase = true)
    }

    fun retryAt(resetHeader: String?, retryAfter: String?, now: Long): Long? {
        resetHeader?.toLongOrNull()?.let { seconds ->
            return (seconds * 1_000L).takeIf { it > now }
        }
        retryAfter?.toLongOrNull()?.let { seconds ->
            return (now + seconds.coerceAtLeast(0L) * 1_000L).takeIf { it > now }
        }
        if (!retryAfter.isNullOrBlank()) {
            val parsed = runCatching {
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).parse(retryAfter)?.time
            }.getOrNull()
            if (parsed != null && parsed > now) return parsed
        }
        return null
    }

    fun retryDescription(resetAt: Long): String = runCatching {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(resetAt))
    }.getOrDefault("\u7a0d\u540e")

    internal fun trustedGithubUrl(raw: String): String? = runCatching {
        val uri = URI(raw)
        uri.takeIf {
            it.scheme.equals("https", true) &&
                (it.host.equals("github.com", true) || it.host.endsWith(".githubusercontent.com", true))
        }?.toString()
    }.getOrNull()

    internal fun isVersion(value: String): Boolean = Regex("\\d+(?:\\.\\d+){1,3}").matches(value)
}
