package com.omniplayer.network

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CancellableContinuation
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/**
 * 按“脚本与解析设置”加载 userscript。
 * 优先读取本地脚本文件，否则下载远程脚本并缓存；任何失败都返回 null，
 * 调用方据此回退到内置解析逻辑，保证原行为不受影响。
 */
object NetworkScriptLoader {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val TIMEOUT_MS = 12_000
    private const val MIRROR_TIMEOUT_MS = 8_000
    private const val DIRECTORY = "network-scripts"
    private const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private val LEGACY_CACHE_FILE = Regex("cache-[0-9a-f]{64}\\.js")
    @Volatile private var legacyDiskCacheMigrationAttempted = false

    private var cachedKey: String? = null
    private var cachedCode: String? = null
    private var refreshKey: String? = null
    private val inFlightLoads = mutableMapOf<String, CompletableDeferred<String?>>()
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Warm the configured userscript while the user browses, before playback is requested. */
    fun preload(context: Context) {
        refreshScope.launch { runCatching { load(context.applicationContext) } }
    }

    @Synchronized
    fun clearDiskCache(context: Context) {
        cachedKey = null
        cachedCode = null
        File(com.omniplayer.core.FeatureDownloadDirectories.cacheDirectory(context, "network"), "scripts")
            .deleteRecursively()
    }

    suspend fun load(context: Context): String? {
        val appContext = context.applicationContext
        val source = withContext(Dispatchers.IO) { NetworkScriptConfig.load(appContext) }
        val key = if (source.useLocalFile) source.localFilePath else source.remoteUrl
        if (key.isBlank()) return null
        if (cachedKey == key) cachedCode?.let { return it }

        var ownsLoad = false
        val pending = synchronized(this) {
            inFlightLoads[key] ?: CompletableDeferred<String?>().also {
                inFlightLoads[key] = it
                ownsLoad = true
            }
        }
        if (ownsLoad) {
            refreshScope.launch {
                try {
                    val code = loadConfigured(appContext, source, key)
                    synchronized(this@NetworkScriptLoader) {
                        cachedKey = key
                        cachedCode = code
                    }
                    pending.complete(code)
                } catch (error: Exception) {
                    Log.w(TAG, "userscript load failed", error)
                    pending.complete(null)
                } finally {
                    synchronized(this@NetworkScriptLoader) { inFlightLoads.remove(key, pending) }
                }
            }
        }
        return pending.await()
    }

    private suspend fun loadConfigured(
        context: Context,
        source: NetworkScriptSource,
        key: String
    ): String? = withContext(Dispatchers.IO) {
        if (source.useLocalFile) {
            val local = readLocal(key)?.takeIf { it.isNotBlank() }
            return@withContext local
        }

        val candidates = remoteCandidates(key)
        val diskCache = candidates.asSequence().map { cacheFile(context, it) }.mapNotNull(::readCache).firstOrNull()
        if (diskCache != null) {
            refreshCacheInBackground(context.applicationContext, key)
            return@withContext diskCache
        }

        download(context, key)?.takeIf { it.isNotBlank() }
    }

    /** 设置发生变化后丢弃内存缓存，下一次使用时重新读取或下载。 */
    fun invalidate() {
        cachedKey = null
        cachedCode = null
    }

    private fun refreshCacheInBackground(context: Context, address: String) {
        synchronized(this) {
            if (refreshKey == address) return
            refreshKey = address
        }
        refreshScope.launch {
            try {
                val fresh = download(context, address)?.takeIf { it.isNotBlank() } ?: return@launch
                synchronized(this@NetworkScriptLoader) {
                    if (cachedKey == address) cachedCode = fresh
                }
            } finally {
                synchronized(this@NetworkScriptLoader) {
                    if (refreshKey == address) refreshKey = null
                }
            }
        }
    }

    private fun readLocal(path: String): String? = runCatching {
        val file = File(path)
        if (!file.isFile || file.length() !in 1..MAX_BYTES.toLong()) return null
        file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() }
    }.getOrNull()

    private suspend fun download(context: Context, address: String): String? = coroutineScope {
        val candidates = remoteCandidates(address)
        val firstResult = CompletableDeferred<Pair<String, String>>()
        val jobs = candidates.mapIndexed { index, candidate ->
            val timeoutMs = if (index == 0) TIMEOUT_MS else MIRROR_TIMEOUT_MS
            launch {
                val fresh = runCatching { fetch(candidate, timeoutMs) }.getOrNull()
                if (fresh != null) {
                    firstResult.complete(candidate to fresh)
                } else {
                    Log.w(TAG, "userscript fetch failed host=${runCatching { URL(candidate).host }.getOrDefault("unknown")}")
                }
            }
        }
        val winner = withTimeoutOrNull(TIMEOUT_MS.toLong()) { firstResult.await() }
        jobs.forEach { it.cancel() }
        if (winner == null) {
            return@coroutineScope candidates.asSequence()
                .map { cacheFile(context, it) }
                .mapNotNull(::readCache)
                .firstOrNull()
        }
        val (candidate, code) = winner
        writeCache(cacheFile(context, candidate), code)
        if (candidate != address) writeCache(cacheFile(context, address), code)
        code
    }

    internal fun remoteCandidates(address: String): List<String> =
        if (address == NetworkScriptConfig.DEFAULT_URL) listOf(address) + DEFAULT_MIRRORS else listOf(address)

    private fun writeCache(cache: File, code: String) {
        runCatching {
            val temporary = File(cache.parentFile, "${cache.name}.tmp")
            temporary.writeText(code, Charsets.UTF_8)
            if (!temporary.renameTo(cache)) {
                temporary.copyTo(cache, overwrite = true)
                temporary.delete()
            }
        }
    }

    private fun readCache(cache: File): String? = runCatching {
        cache.takeIf { it.isFile && it.length() in 1..MAX_BYTES.toLong() }
            ?.readText(Charsets.UTF_8)
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private suspend fun fetch(address: String, timeoutMs: Int): String? = suspendCancellableCoroutine { continuation ->
        val connectionRef = AtomicReference<HttpURLConnection?>()
        continuation.invokeOnCancellation { connectionRef.get()?.disconnect() }
        Dispatchers.IO.dispatch(continuation.context) {
            val result = fetchBlocking(address, timeoutMs, connectionRef, continuation)
            if (continuation.isActive) continuation.resume(result)
        }
    }

    private fun fetchBlocking(
        address: String,
        timeoutMs: Int,
        connectionRef: AtomicReference<HttpURLConnection?>,
        continuation: CancellableContinuation<String?>
    ): String? {
        val url = runCatching { URL(address) }.getOrNull() ?: return null
        if (url.protocol != "http" && url.protocol != "https") return null
        val connection = runCatching { url.openConnection() as HttpURLConnection }.getOrNull() ?: return null
        connectionRef.set(connection)
        return try {
            if (!continuation.isActive) return null
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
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
            connectionRef.compareAndSet(connection, null)
        }
    }

    private fun cacheFile(context: Context, address: String): File {
        migrateLegacyDiskCache(context)
        val directory = File(com.omniplayer.core.FeatureDownloadDirectories.cachePath(context, "network"), "scripts").apply { mkdirs() }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(address.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "cache-$digest.js")
    }

    @Synchronized
    private fun migrateLegacyDiskCache(context: Context) {
        if (legacyDiskCacheMigrationAttempted) return
        val legacy = File(context.filesDir, DIRECTORY)
        val target = File(com.omniplayer.core.FeatureDownloadDirectories.cachePath(context, "network"), "scripts")
        legacy.listFiles().orEmpty()
            .filter { it.isFile && LEGACY_CACHE_FILE.matches(it.name) }
            .forEach { source ->
                val destination = File(target, source.name)
                runCatching {
                    if (destination.isFile) {
                        if (source.length() == destination.length() && source.readBytes().contentEquals(destination.readBytes())) source.delete()
                    } else {
                        target.mkdirs()
                        if (source.renameTo(destination) || (source.copyTo(destination).length() == source.length() && source.delete())) Unit
                        else destination.delete()
                    }
                }
            }
        legacyDiskCacheMigrationAttempted = true
    }

    private const val TAG = "NetworkScriptLoader"
    private val DEFAULT_MIRRORS = listOf(
        "https://fastly.jsdelivr.net/gh/88lin/video_vip@main/video_vip.user.js",
        "https://raw.githubusercontent.com/88lin/video_vip/main/video_vip.user.js"
    )
}
