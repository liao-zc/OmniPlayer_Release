package com.omniplayer.core

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import com.omniplayer.core.media.MediaNetworkDiagnostics
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Release lookup and durable state for resumable app updates. */
object AppUpdater {
    data class Release(val version: String, val apkUrl: String, val pageUrl: String, val notes: String = "", val sha256: String? = null, val sizeBytes: Long = 0L)
    const val ACTION_INSTALL_READY = "com.omniplayer.UPDATE_INSTALL_READY"
    private const val MANIFEST_FALLBACK = "https://github.com/liao-zc/OmniPlayer/releases/latest/download/update-manifest.json"
    private const val MIRROR_MANIFEST_FALLBACK = "https://github.com/liao-zc/OmniPlayer_Release/releases/latest/download/update-manifest.json"
    private const val API = "https://api.github.com/repos/liao-zc/OmniPlayer/releases/latest"
    private const val FALLBACK_API = "https://api.github.com/repos/liao-zc/OmniPlayer_Release/releases/latest"
    private const val CACHE_TTL_MS = 12L * 60 * 60 * 1_000
    private const val FAILURE_RETRY_MS = 15L * 60 * 1_000
    private const val RELEASE_CHECK_CONNECT_TIMEOUT_MS = 10_000
    private const val RELEASE_CHECK_READ_TIMEOUT_MS = 20_000
    private const val MANIFEST_CACHE = "update-manifest-cache"
    private const val MANIFEST_FETCHED_AT = "update-manifest-fetched-at"
    private const val API_CACHE = "update-release-api-cache"
    private const val API_FETCHED_AT = "update-release-api-fetched-at"
    private const val API_ENDPOINT_CACHE_PREFIX = "update-release-api-endpoint-"
    private const val API_ENDPOINT_ETAG_PREFIX = "update-release-api-etag-"
    private const val API_RATE_LIMIT_UNTIL = "update-release-api-rate-limit-until"
    private const val CHECK_RETRY_UNTIL = "update-check-retry-until"

    suspend fun latest(context: Context, forceRefresh: Boolean = false): Release? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        reconcileInstalledUpdate(context)
        val prefs = SettingsStore.prefs(context)
        val now = System.currentTimeMillis()
        val abis = if (Build.VERSION.SDK_INT >= 21) Build.SUPPORTED_ABIS.toList() else listOf(Build.CPU_ABI)
        val cachedApi = prefs.getString(API_CACHE, null)
        val cachedApiRelease = cachedApi?.let { UpdateManifestParser.parseReleaseApi(it, abis) }
        if (!forceRefresh && cachedApiRelease != null && UpdateManifestParser.isCacheFresh(
                prefs.getLong(API_FETCHED_AT, 0L), now, CACHE_TTL_MS
            )) {
            return@withContext newerRelease(context, cachedApiRelease)
        }

        val cachedManifest = prefs.getString(MANIFEST_CACHE, null)
        val cachedManifestRelease = cachedManifest?.let { UpdateManifestParser.parseManifest(it, abis) }
        val rateLimitUntil = prefs.getLong(API_RATE_LIMIT_UNTIL, 0L)
        if (rateLimitUntil > now) {
            cachedApiRelease?.let { return@withContext newerRelease(context, it) }
        }

        val retryUntil = prefs.getLong(CHECK_RETRY_UNTIL, 0L)
        if (!forceRefresh && retryUntil > now) {
            cachedApiRelease?.let { return@withContext newerRelease(context, it) }
            cachedManifestRelease?.let { return@withContext newerRelease(context, it) }
            throw IOException("\u66f4\u65b0\u68c0\u67e5\u5df2\u5ef6\u540e\uff0c\u5c06\u4e8e ${UpdateManifestParser.retryDescription(retryUntil)} \u540e\u91cd\u8bd5\u3002")
        }

        var lastApiError: IOException? = null
        // Query the public Releases API first. A rate limit applies to both
        // repositories, so do not spend another request against the mirror.
        if (rateLimitUntil <= now) {
            for (api in listOf(API, FALLBACK_API)) {
                try {
                    val releaseJson = fetchReleaseApi(context, api, prefs, forceRefresh)
                    if (releaseJson != null) {
                        prefs.edit().putString(API_CACHE, releaseJson)
                            .putLong(API_FETCHED_AT, System.currentTimeMillis())
                            .remove(API_RATE_LIMIT_UNTIL).remove(CHECK_RETRY_UNTIL).apply()
                        UpdateManifestParser.parseReleaseApi(releaseJson, abis)?.let { release ->
                            return@withContext newerRelease(context, release)
                        }
                        lastApiError = IOException("Latest GitHub release has no APK for this device ABI.")
                    }
                } catch (error: IOException) {
                    lastApiError = error
                    if (prefs.getLong(API_RATE_LIMIT_UNTIL, 0L) > System.currentTimeMillis()) break
                }
            }
        }

        // Static manifests remain an API-independent fallback for weak networks,
        // temporary GitHub API failures, and unauthenticated API rate limits.
        var lastManifestError: IOException? = null
        for (manifestUrl in listOf(MANIFEST_FALLBACK, MIRROR_MANIFEST_FALLBACK)) {
            try {
                val manifest = fetchManifest(context, prefs, manifestUrl, forceRefresh)
                if (manifest != null) {
                    UpdateManifestParser.parseManifest(manifest, abis)?.let { release ->
                        prefs.edit().remove(CHECK_RETRY_UNTIL).apply()
                        return@withContext newerRelease(context, release)
                    }
                    lastManifestError = IOException("Update manifest has no valid APK for this device ABI.")
                }
            } catch (error: IOException) {
                lastManifestError = error
            }
        }

        if (!forceRefresh) {
            cachedApiRelease?.let { return@withContext newerRelease(context, it) }
            cachedManifestRelease?.let { return@withContext newerRelease(context, it) }
        }
        val retryAt = System.currentTimeMillis() + FAILURE_RETRY_MS
        prefs.edit().putLong(CHECK_RETRY_UNTIL, retryAt).apply()
        val rateLimitedUntil = prefs.getLong(API_RATE_LIMIT_UNTIL, 0L)
        val failure = if (rateLimitedUntil > System.currentTimeMillis()) {
            IOException(rateLimitError(rateLimitedUntil), lastManifestError ?: lastApiError)
        } else lastManifestError ?: lastApiError
        throw IOException("\u65e0\u6cd5\u83b7\u53d6\u7248\u672c\u4fe1\u606f\u3002${failure?.localizedMessage.orEmpty()}", failure)
    }

    private fun fetchManifest(context: Context, prefs: android.content.SharedPreferences, endpoint: String, forceRefresh: Boolean): String? {
        val endpointKey = endpoint.hashCode().toUInt().toString(16)
        val cached = prefs.getString("update-manifest-$endpointKey", null)
        val startedAt = SystemClock.elapsedRealtime()
        MediaNetworkDiagnostics.logStart(context, "update-manifest", endpoint)
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = RELEASE_CHECK_CONNECT_TIMEOUT_MS
            connection.readTimeout = RELEASE_CHECK_READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "OmniPlayer-Android")
            if (forceRefresh) connection.setRequestProperty("Cache-Control", "no-cache")
            prefs.getString("update-manifest-etag-$endpointKey", null)?.let {
                connection.setRequestProperty("If-None-Match", it)
            }
            val code = connection.responseCode
            MediaNetworkDiagnostics.logResponse(context, "update-manifest", endpoint, code, SystemClock.elapsedRealtime() - startedAt)
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                val value = cached ?: throw IOException("Update manifest returned HTTP 304 without an endpoint cache.")
                prefs.edit().putString(MANIFEST_CACHE, value)
                    .putLong(MANIFEST_FETCHED_AT, System.currentTimeMillis()).apply()
                return value
            }
            if (code == HttpURLConnection.HTTP_NOT_FOUND) throw IOException("Update manifest was not found.")
            if (code !in 200..299) throw IOException("Update manifest returned HTTP $code.")
            val value = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            MediaNetworkDiagnostics.logComplete(context, "update-manifest", endpoint, value.length.toLong(), SystemClock.elapsedRealtime() - startedAt)
            prefs.edit().putString("update-manifest-$endpointKey", value)
                .putString(MANIFEST_CACHE, value)
                .putLong(MANIFEST_FETCHED_AT, System.currentTimeMillis())
                .remove(CHECK_RETRY_UNTIL)
                .apply()
            connection.getHeaderField("ETag")?.let { etag ->
                prefs.edit().putString("update-manifest-etag-$endpointKey", etag).apply()
            }
            return value
        } catch (error: IOException) {
            MediaNetworkDiagnostics.logFailure(context, "update-manifest", endpoint, error)
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun fetchReleaseApi(
        context: Context,
        endpoint: String,
        prefs: android.content.SharedPreferences,
        forceRefresh: Boolean
    ): String? {
        val endpointKey = endpoint.hashCode().toUInt().toString(16)
        val endpointCacheKey = API_ENDPOINT_CACHE_PREFIX + endpointKey
        var lastError: IOException? = null
        for (attempt in 0..2) {
            val startedAt = SystemClock.elapsedRealtime()
            MediaNetworkDiagnostics.logStart(context, "update-release-api", endpoint)
            val connection = URL(endpoint).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = RELEASE_CHECK_CONNECT_TIMEOUT_MS
                connection.readTimeout = RELEASE_CHECK_READ_TIMEOUT_MS
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "OmniPlayer-Android")
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                if (forceRefresh) connection.setRequestProperty("Cache-Control", "no-cache")
                prefs.getString(API_ENDPOINT_ETAG_PREFIX + endpointKey, null)?.let {
                    connection.setRequestProperty("If-None-Match", it)
                }
                val code = connection.responseCode
                MediaNetworkDiagnostics.logResponse(context, "update-release-api", endpoint, code, SystemClock.elapsedRealtime() - startedAt)
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    val value = prefs.getString(endpointCacheKey, null)
                        ?: throw IOException("GitHub Releases API returned HTTP 304 without a cached response.")
                    prefs.edit().putString(API_CACHE, value)
                        .putLong(API_FETCHED_AT, System.currentTimeMillis()).remove(CHECK_RETRY_UNTIL).apply()
                MediaNetworkDiagnostics.logComplete(
                    context,
                    "update-release-api",
                    endpoint,
                    value.length.toLong(),
                    SystemClock.elapsedRealtime() - startedAt
                )
                    return value
                }
                if (code !in 200..299) {
                    val body = runCatching {
                        connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    }.getOrDefault("")
                    val remaining = connection.getHeaderField("X-RateLimit-Remaining")
                    val retryAfter = connection.getHeaderField("Retry-After")
                    if (UpdateManifestParser.isRateLimited(code, remaining, retryAfter, body)) {
                        val resetAt = UpdateManifestParser.retryAt(
                            connection.getHeaderField("X-RateLimit-Reset"), retryAfter, System.currentTimeMillis()
                        ) ?: (System.currentTimeMillis() + 60 * 60 * 1_000L)
                        prefs.edit().putLong(API_RATE_LIMIT_UNTIL, resetAt).remove(CHECK_RETRY_UNTIL).apply()
                        throw IOException(rateLimitError(resetAt))
                    }
                    lastError = IOException("Release API returned HTTP $code (${connection.responseMessage.orEmpty()}).")
                    if (code in 400..499 || attempt == 2) return null
                    throw lastError!!
                }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                MediaNetworkDiagnostics.logComplete(context, "update-release-api", endpoint, body.length.toLong(), SystemClock.elapsedRealtime() - startedAt)
                val editor = prefs.edit().putString(endpointCacheKey, body)
                connection.getHeaderField("ETag")?.let { editor.putString(API_ENDPOINT_ETAG_PREFIX + endpointKey, it) }
                editor.apply()
                return body
            } catch (error: IOException) {
                MediaNetworkDiagnostics.logFailure(context, "update-release-api", endpoint, error, attempt + 1)
                if (prefs.getLong(API_RATE_LIMIT_UNTIL, 0L) > System.currentTimeMillis()) throw error
                lastError = error
                if (attempt == 2) break
                kotlinx.coroutines.delay(800L shl attempt)
            } finally {
                connection.disconnect()
            }
        }
        throw lastError ?: IOException("Release API request failed.")
    }

    private fun newerRelease(context: Context, release: Release): Release? {
        val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
        return release.takeIf { compareVersions(it.version, current) > 0 }
    }

    private fun rateLimitError(resetAt: Long): String =
        "GitHub API \u6682\u65f6\u9650\u6d41\uff0c\u9884\u8ba1 ${UpdateManifestParser.retryDescription(resetAt)} \u540e\u6062\u590d\u3002"

    internal fun compareVersions(a: String, b: String): Int {
        val x = Regex("\\d+").findAll(a).map { it.value.toInt() }.toList()
        val y = Regex("\\d+").findAll(b).map { it.value.toInt() }.toList()
        for (i in 0 until maxOf(x.size, y.size)) (x.getOrNull(i) ?: 0).compareTo(y.getOrNull(i) ?: 0).let { if (it != 0) return it }
        return 0
    }

    /** Clear an installer left behind after Android has already installed that version. */
    fun reconcileInstalledUpdate(context: Context): Boolean {
        val prefs = SettingsStore.prefs(context)
        val apkPaths = listOf("pending-update-apk", "update-apk-path").mapNotNull { prefs.getString(it, null) }.distinct()
        val targetVersion = prefs.getString("update-version", null)?.removePrefix("v")?.takeIf { it.isNotBlank() }
            ?: apkPaths.asSequence().mapNotNull { path -> Regex("(?i)OmniPlayer-([0-9]+(?:\\.[0-9]+)+)").find(File(path).name)?.groupValues?.get(1) }.firstOrNull()
            ?: return false
        val installedVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty().removePrefix("v")
        }.getOrDefault("")
        if (installedVersion.isBlank() || compareVersions(installedVersion, targetVersion) < 0) return false

        apkPaths.forEach { path ->
                val apk = File(path)
                runCatching { apk.delete() }
                runCatching { File(apk.parentFile, apk.name + ".part").delete() }
            }
        prefs.edit().remove("pending-update-apk").remove("update-apk-path").remove("update-url")
            .remove("update-version").remove("update-notes").remove("update-sha256").putString("update-state", "installed")
            .putLong("update-bytes", 0L).putLong("update-total", 0L).apply()
        PendingUpdateInstaller.markInstalled()
        UpdateInstallNotice.clear(context)
        return true
    }

    /** Forget only updater state whose APK and partial download were removed by reinstall. */
    fun reconcileMissingUpdateArtifact(context: Context): Boolean {
        val prefs = SettingsStore.prefs(context)
        val paths = listOf("pending-update-apk", "update-apk-path").mapNotNull { prefs.getString(it, null) }.distinct()
        if (paths.isEmpty()) return false
        val hasInstaller = paths.any { path ->
            val apk = File(path)
            apk.isFile || File(apk.parentFile, apk.name + ".part").isFile
        }
        if (hasInstaller) return false
        prefs.edit().remove("pending-update-apk").remove("update-apk-path").remove("update-url")
            .remove("update-version").remove("update-notes").remove("update-sha256").putString("update-state", "idle")
            .putLong("update-bytes", 0L).putLong("update-total", 0L).apply()
        return true
    }

    /** Move update artifacts out of Android's singular Download directory. */
    fun migrateLegacyUpdateDirectory(context: Context) {
        val filesRoot = context.getExternalFilesDir(null) ?: context.filesDir
        val legacy = File(filesRoot, "Download")
        if (!legacy.isDirectory) return
        val target = File(filesRoot, "Downloads")
        if (!target.isDirectory && !target.mkdirs()) return

        val movedPaths = mutableMapOf<String, String>()
        val mappedNames = mutableMapOf<String, String>()
        legacy.listFiles()?.sortedBy { it.name.endsWith(".part") }?.forEach { source ->
            if (!source.isFile) return@forEach
            val isPart = source.name.endsWith(".part")
            val sourceBaseName = if (isPart) source.name.removeSuffix(".part") else source.name
            val mappedBaseName = mappedNames[sourceBaseName]
            var destinationName = if (isPart && mappedBaseName != null) "$mappedBaseName.part" else source.name
            var destination = File(target, destinationName)
            if (destination.exists()) {
                val sameFile = sameFileContents(source, destination)
                if (sameFile) {
                    source.delete()
                    movedPaths[source.absolutePath] = destination.absolutePath
                    if (!isPart) mappedNames[sourceBaseName] = destination.name
                    return@forEach
                }
                if (isPart) {
                    val stem = (mappedBaseName ?: sourceBaseName).removeSuffix(".apk")
                    val suffix = if ((mappedBaseName ?: sourceBaseName).endsWith(".apk")) ".apk" else ""
                    destinationName = "$stem-legacy${System.currentTimeMillis()}$suffix.part"
                } else {
                    val stem = sourceBaseName.removeSuffix(".apk")
                    val suffix = if (sourceBaseName.endsWith(".apk")) ".apk" else ""
                    destinationName = "$stem-legacy${System.currentTimeMillis()}$suffix"
                }
                destination = File(target, destinationName)
            }
            val moved = source.renameTo(destination) || runCatching {
                source.inputStream().buffered().use { input ->
                    destination.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                source.length() == destination.length() && source.delete()
            }.getOrDefault(false)
            if (!moved) return@forEach
            movedPaths[source.absolutePath] = destination.absolutePath
            if (isPart) {
                val oldApkPath = File(legacy, sourceBaseName).absolutePath
                val newApkPath = File(target, (mappedBaseName ?: sourceBaseName)).absolutePath
                movedPaths.putIfAbsent(oldApkPath, newApkPath)
            } else {
                mappedNames[sourceBaseName] = destination.name
            }
        }

        if (movedPaths.isNotEmpty()) {
            val prefs = SettingsStore.prefs(context)
            val editor = prefs.edit()
            listOf("pending-update-apk", "update-apk-path").forEach { key ->
                prefs.getString(key, null)?.let(movedPaths::get)?.let { editor.putString(key, it) }
            }
            editor.apply()
        }
        legacy.delete()
    }

    private fun sameFileContents(first: File, second: File): Boolean {
        if (!first.isFile || !second.isFile || first.length() != second.length()) return false
        return runCatching {
            first.inputStream().buffered().use { left ->
                second.inputStream().buffered().use { right ->
                    val leftBuffer = ByteArray(64 * 1024)
                    val rightBuffer = ByteArray(leftBuffer.size)
                    var equal = true
                    var finished = false
                    while (equal && !finished) {
                        val leftCount = left.read(leftBuffer)
                        val rightCount = right.read(rightBuffer)
                        when {
                            leftCount != rightCount -> equal = false
                            leftCount < 0 -> finished = true
                            else -> for (index in 0 until leftCount) {
                                if (leftBuffer[index] != rightBuffer[index]) {
                                    equal = false
                                    break
                                }
                            }
                        }
                    }
                    equal && finished
                }
            }
        }.getOrDefault(false)
    }

    fun enqueue(context: Context, release: Release) {
        if (compareVersions(installedVersion(context), release.version) >= 0) {
            reconcileInstalledUpdate(context)
            return
        }
        val prefs = SettingsStore.prefs(context)
        val same = prefs.getString("update-url", null) == release.apkUrl
        val apkName = "OmniPlayer-${release.version}.apk"
        val apk = File(File(context.getExternalFilesDir(null) ?: context.filesDir, "Downloads"), apkName)
        if (apk.isFile && apk.length() > 0L && prefs.getString("pending-update-apk", null) == apk.absolutePath) {
            install(context, apk)
            return
        }
        val state = prefs.getString("update-state", "")
        val alreadyDownloading = UpdateTransferPolicy.preserveActiveDownload(same, state)
        val knownTotal = if (same) maxOf(prefs.getLong("update-total", 0L), release.sizeBytes) else release.sizeBytes
        prefs.edit().putString("update-url", release.apkUrl).putString("update-version", release.version)
            .putString("update-notes", release.notes).putString("update-sha256", release.sha256).putString("update-apk-path", apk.absolutePath)
            .putString("update-state", when { alreadyDownloading -> "downloading"; same && state == "queued" -> "queued"; same && state == "paused" -> "paused"; same && apk.exists() -> "paused"; else -> "queued" })
            .putLong("update-bytes", if (same) maxOf(prefs.getLong("update-bytes", 0L), apk.length()) else 0L)
            .putLong("update-total", knownTotal).apply()
        if (!same && apk.exists()) apk.delete()
        if (!alreadyDownloading) start(context)
    }

    fun updateKnownAssetSize(context: Context, release: Release) {
        if (release.sizeBytes <= 0L) return
        val prefs = SettingsStore.prefs(context)
        if (prefs.getString("update-url", null) != release.apkUrl ||
            prefs.getString("update-version", null) != release.version
        ) return
        val knownTotal = prefs.getLong("update-total", 0L)
        if (knownTotal < release.sizeBytes) prefs.edit().putLong("update-total", release.sizeBytes).apply()
    }

    fun start(context: Context) {
        val intent = Intent(context, UpdateTransferService::class.java).setAction(UpdateTransferService.ACTION_START)
        androidx.core.content.ContextCompat.startForegroundService(context, intent)
    }

    fun pause(context: Context) {
        SettingsStore.prefs(context).edit().putString("update-state", "paused").apply()
    }

    fun resume(context: Context) {
        SettingsStore.prefs(context).edit().putString("update-state", "queued").apply()
        start(context)
    }

    fun installerIntent(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        return Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun install(context: Context, apk: File) {
        // Preserve preferences, favorites, histories, and task metadata before Android
        // takes the app to the package installer. Media itself lives in Movies/OmniPlayer.
        UserDataBackup.snapshot(context)
        val targetVersion = SettingsStore.prefs(context).getString("update-version", null).orEmpty()
        if (targetVersion.isNotBlank() && compareVersions(installedVersion(context), targetVersion) >= 0) {
            reconcileInstalledUpdate(context)
            return
        }
        SettingsStore.prefs(context).edit().putString("pending-update-apk", apk.absolutePath).putString("update-state", "ready").apply()
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            PendingUpdateInstaller.notePermissionPrompted()
            val permission = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(permission) }
        } else runCatching { context.startActivity(installerIntent(context, apk)) }
    }

    private fun installedVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }.getOrDefault("0")
}

object UpdatePromptGate { @Volatile var promptedThisProcess = false }

object PendingUpdateInstaller {
    @Volatile private var attemptedThisProcess = false
    @Volatile private var permissionPromptedThisProcess = false
    fun resetForAppLaunch() { attemptedThisProcess = false; permissionPromptedThisProcess = false }
    fun notePermissionPrompted() { permissionPromptedThisProcess = true }
    fun markInstalled() { attemptedThisProcess = true; permissionPromptedThisProcess = false }
    fun resume(activity: Activity) {
        if (AppUpdater.reconcileInstalledUpdate(activity)) return
        if (attemptedThisProcess) return
        val prefs = SettingsStore.prefs(activity)
        val apk = prefs.getString("pending-update-apk", null)?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
            ?: prefs.getString("update-apk-path", null)?.let(::File)?.takeIf { it.isFile && it.length() > 0L && prefs.getString("update-state", "") == "ready" }
            ?: return
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            if (!permissionPromptedThisProcess) {
                permissionPromptedThisProcess = true
                val permission = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                runCatching { activity.startActivity(permission) }
            }
            return
        }
        attemptedThisProcess = true
        runCatching { activity.startActivity(AppUpdater.installerIntent(activity, apk)) }
    }
}
