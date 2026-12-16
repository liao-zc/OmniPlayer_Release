package com.omniplayer.network

import android.content.Context
import java.io.File

/** The configurable source for the network playback userscript. */
data class NetworkScriptSource(
    val remoteUrl: String,
    val localFilePath: String,
    val useLocalFile: Boolean,
    val desktopUserAgent: Boolean
) {
    val displayValue: String
        get() = if (useLocalFile) localFilePath else remoteUrl
}

object NetworkScriptConfig {
    const val DEFAULT_URL = "https://cdn.jsdelivr.net/gh/88lin/video_vip@main/video_vip.user.js"

    private const val PREFS = "network-script-config"
    private const val KEY_URL = "remote-url"
    private const val KEY_LOCAL_FILE = "local-file"
    private const val KEY_USE_LOCAL = "use-local-file"
    private const val KEY_DESKTOP_UA = "desktop-user-agent"

    fun load(context: Context): NetworkScriptSource {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return NetworkScriptSource(
            remoteUrl = prefs.getString(KEY_URL, DEFAULT_URL)?.takeIf(String::isNotBlank) ?: DEFAULT_URL,
            localFilePath = prefs.getString(KEY_LOCAL_FILE, "").orEmpty(),
            useLocalFile = prefs.getBoolean(KEY_USE_LOCAL, false),
            desktopUserAgent = prefs.getBoolean(KEY_DESKTOP_UA, false)
        )
    }

    fun saveDesktopUserAgent(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_DESKTOP_UA, enabled)
            .apply()
    }

    fun saveRemote(context: Context, url: String) {
        require(url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) {
            "脚本地址必须是 HTTP 或 HTTPS 地址"
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_URL, url.trim())
            .putBoolean(KEY_USE_LOCAL, false)
            .apply()
    }

    fun saveLocal(context: Context, file: File) {
        require(file.isFile && file.extension.equals("js", ignoreCase = true)) { "请选择 JavaScript 脚本文件（.js）" }
        val directory = File(context.filesDir, "network-scripts").apply { mkdirs() }
        val safeName = file.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(100).ifBlank { "network.user.js" }
        val target = File(directory, safeName)
        val temporary = File(directory, "$safeName.tmp")
        file.inputStream().use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
        check(temporary.renameTo(target) || temporary.copyTo(target, overwrite = true).exists()) { "无法保存脚本文件" }
        temporary.delete()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LOCAL_FILE, target.absolutePath)
            .putBoolean(KEY_USE_LOCAL, true)
            .apply()
    }

    fun useDefault(context: Context) = saveRemote(context, DEFAULT_URL)
}