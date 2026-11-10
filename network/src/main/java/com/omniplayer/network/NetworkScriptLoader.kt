package com.omniplayer.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 按“脚本与解析设置”加载 userscript。
 * 优先读取本地脚本文件，否则下载远程脚本并缓存；任何失败都返回 null，
 * 调用方据此回退到内置解析逻辑，保证原行为不受影响。
 */
object NetworkScriptLoader {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val TIMEOUT_MS = 12_000
    private const val DIRECTORY = "network-scripts"
    private const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"

    private var cachedKey: String? = null
    private var cachedCode: String? = null

    suspend fun load(context: Context): String? = withContext(Dispatchers.IO) {
        val source = NetworkScriptConfig.load(context)
        val key = if (source.useLocalFile) source.localFilePath else source.remoteUrl
        if (key.isBlank()) return@withContext null
        if (cachedKey == key) cachedCode?.let { return@withContext it }
        val code = if (source.useLocalFile) readLocal(key) else download(context, key)
        val valid = code?.takeIf { it.isNotBlank() }
        if (valid != null) {
            cachedKey = key
            cachedCode = valid
        }
        valid
    }

    /** 设置发生变化后丢弃内存缓存，下一次使用时重新读取或下载。 */
    fun invalidate() {
        cachedKey = null
        cachedCode = null
    }

    private fun readLocal(path: String): String? = runCatching {
        val file = File(path)
        if (!file.isFile || file.length() !in 1..MAX_BYTES.toLong()) return null
        file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun download(context: Context, address: String): String? {
        val cache = cacheFile(context, address)
        val fresh = runCatching { fetch(address) }.getOrNull()
        if (fresh != null) {
            runCatching {
                val temporary = File(cache.parentFile, "${cache.name}.tmp")
                temporary.writeText(fresh, Charsets.UTF_8)
                if (!temporary.renameTo(cache)) {
                    temporary.copyTo(cache, overwrite = true)
                    temporary.delete()
                }
            }
            return fresh
        }
        return runCatching {
            cache.takeIf { it.isFile && it.length() in 1..MAX_BYTES.toLong() }
                ?.readText(Charsets.UTF_8)
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun fetch(address: String): String? {
        val url = runCatching { URL(address) }.getOrNull() ?: return null
        if (url.protocol != "http" && url.protocol != "https") return null
        val connection = runCatching { url.openConnection() as HttpURLConnection }.getOrNull() ?: return null
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", AGENT)
            connection.setRequestProperty("Accept", "application/javascript,text/javascript,*/*")
            if (connection.responseCode !in 200..299) return null
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BYTES) return null
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun cacheFile(context: Context, address: String): File {
        val directory = File(context.filesDir, DIRECTORY).apply { mkdirs() }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(address.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "cache-$digest.js")
    }
}