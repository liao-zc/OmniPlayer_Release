package com.omniplayer.core

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Release lookup and durable state for resumable app updates. */
object AppUpdater {
    data class Release(val version: String, val apkUrl: String, val pageUrl: String, val notes: String = "", val sha256: String? = null)
    const val ACTION_INSTALL_READY = "com.omniplayer.UPDATE_INSTALL_READY"
    private const val API = "https://api.github.com/repos/liao-zc/OmniPlayer/releases/latest"
    private const val FALLBACK_API = "https://api.github.com/repos/liao-zc/OmniPlayer_Release/releases/latest"

    suspend fun latest(context: Context): Release? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        reconcileInstalledUpdate(context)
        var lastError: IOException? = null
        var fetchedJson: JSONObject? = null
        // The primary repository may be private. Android has no GitHub login
        // credentials, so visibility/authentication errors fall through to the
        // public release-only repository without prompting the user.
        for (api in listOf(API, FALLBACK_API)) {
            var endpointError: IOException? = null
            for (attempt in 0..2) {
                val connection = URL(api).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 10_000
                    connection.readTimeout = 15_000
                    connection.instanceFollowRedirects = true
                    connection.setRequestProperty("Accept", "application/vnd.github+json")
                    connection.setRequestProperty("User-Agent", "OmniPlayer-Android")
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        endpointError = IOException("Release API returned HTTP $code (${connection.responseMessage.orEmpty()})")
                        // Retrying 401/403/404 cannot make a private repository public.
                        if (code in 400..499 || attempt == 2) break
                        throw endpointError!!
                    }
                    fetchedJson = JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                    break
                } catch (error: IOException) {
                    endpointError = error
                    if (attempt == 2) break
                    kotlinx.coroutines.delay(800L shl attempt)
                } finally {
                    connection.disconnect()
                }
            }
            if (fetchedJson != null) break
            lastError = endpointError
        }
        val releaseJson = fetchedJson ?: throw IOException("\u65e0\u6cd5\u4ece\u4e3b\u66f4\u65b0\u4ed3\u5e93\u6216\u516c\u5f00\u5907\u7528\u4ed3\u5e93\u83b7\u53d6\u7248\u672c\u4fe1\u606f\u3002 ${lastError?.localizedMessage.orEmpty()}", lastError)
        if (releaseJson.optBoolean("draft") || releaseJson.optBoolean("prerelease")) return@withContext null
        val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
        val remote = releaseJson.optString("tag_name").removePrefix("v")
        val assets = releaseJson.optJSONArray("assets") ?: return@withContext null
        val apks = (0 until assets.length()).map { assets.getJSONObject(it) }.filter { it.optString("name").endsWith(".apk", true) }
        val abis = if (Build.VERSION.SDK_INT >= 21) Build.SUPPORTED_ABIS.toList() else listOf(Build.CPU_ABI)
        val chosen = abis.firstNotNullOfOrNull { abi -> apks.firstOrNull { it.optString("name").contains(abi, true) } }
            ?: apks.firstOrNull { it.optString("name").contains("universal", true) }
            ?: apks.firstOrNull()
        if (chosen == null || compareVersions(remote, current) <= 0) null
        else {
            val digest = chosen.optString("digest").removePrefix("sha256:").takeIf(UpdateTransferPolicy::isSha256)
            Release(remote, chosen.getString("browser_download_url"), releaseJson.optString("html_url"), releaseJson.optString("body").trim(), digest)
        }
    }

    private fun compareVersions(a: String, b: String): Int {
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

    fun enqueue(context: Context, release: Release) {
        if (compareVersions(installedVersion(context), release.version) >= 0) {
            reconcileInstalledUpdate(context)
            return
        }
        val prefs = SettingsStore.prefs(context)
        val same = prefs.getString("update-url", null) == release.apkUrl
        val apkName = "OmniPlayer-${release.version}.apk"
        val apk = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, apkName)
        if (apk.isFile && apk.length() > 0L && prefs.getString("pending-update-apk", null) == apk.absolutePath) {
            install(context, apk)
            return
        }
        prefs.edit().putString("update-url", release.apkUrl).putString("update-version", release.version)
            .putString("update-notes", release.notes).putString("update-sha256", release.sha256).putString("update-apk-path", apk.absolutePath)
            .putString("update-state", if (same && apk.exists()) "paused" else "queued")
            .putLong("update-bytes", if (same) apk.length() else 0L)
            .putLong("update-total", 0L).apply()
        if (!same && apk.exists()) apk.delete()
        start(context)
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
