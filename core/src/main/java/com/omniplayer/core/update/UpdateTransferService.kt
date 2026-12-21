package com.omniplayer.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.omniplayer.core.media.MediaNetworkDiagnostics
import com.omniplayer.core.media.MediaTransferRetry
import java.io.EOFException
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** HTTP Range based updater. Partial data is retained across pause, errors, and process restarts. */
class UpdateTransferService : Service() {
    companion object {
        const val ACTION_START = "com.omniplayer.UPDATE_START"
        private const val CHANNEL = "app_updates"
        private const val BUFFER_SIZE = 64 * 1024
    }
    private val running = AtomicBoolean(false)
    @Volatile private var connection: HttpURLConnection? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        startForeground(41, notification("正在准备更新"))
        if (running.compareAndSet(false, true)) Thread { transfer(startId) }.start()
        return START_NOT_STICKY
    }

    private fun transfer(startId: Int) {
        val prefs = SettingsStore.prefs(this)
        try {
            val url = prefs.getString("update-url", null) ?: error("更新地址缺失")
            val target = prefs.getString("update-apk-path", null)?.let(::File) ?: error("更新文件路径缺失")
            target.parentFile?.mkdirs()
            val part = File(target.parentFile, target.name + ".part")
            var total = prefs.getLong("update-total", 0L).takeIf { it > 0L } ?: -1L
            var completed = false
            var attempt = 0
            while (!completed) {
                if (prefs.getString("update-state", "") == "paused") return
                val requestedOffset = part.length()
                val requestStartedAt = SystemClock.elapsedRealtime()
                var lastDiagnosticAt = requestStartedAt
                var lastDiagnosticBytes = requestedOffset
                MediaNetworkDiagnostics.logStart(this, "app-update-download", url, requestedOffset)
                val request = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000; readTimeout = 60_000; instanceFollowRedirects = true; useCaches = false
                    setRequestProperty("User-Agent", "OmniPlayer-Android")
                    setRequestProperty("Accept-Encoding", "identity")
                    if (requestedOffset > 0L) setRequestProperty("Range", "bytes=$requestedOffset-")
                }
                connection = request
                var retryDelay = 0L
                try {
                    request.connect()
                    val code = request.responseCode
                    MediaNetworkDiagnostics.logResponse(
                        this,
                        "app-update-download",
                        url,
                        code,
                        SystemClock.elapsedRealtime() - requestStartedAt
                    )
                    if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                        throw RetryableUpdateHttpException(
                            "更新服务器返回 HTTP $code（${request.responseMessage.orEmpty()}）",
                            UpdateTransferPolicy.isRetryableStatus(code),
                            request.getHeaderField("Retry-After")
                        )
                    }
                    val plan = UpdateTransferPolicy.plan(code, requestedOffset, request.getHeaderField("Content-Range"), request.contentLengthLong)
                    if (plan.restartFromZero) {
                        check(part.delete() || !part.exists()) { "无法清理错误的续传数据" }
                        throw RetryableUpdateHttpException("服务器返回的断点范围不匹配，已从头重试", retryable = true)
                    }
                    if (plan.writeOffset == 0L && requestedOffset > 0L) check(part.delete() || !part.exists()) { "无法重置更新下载" }
                    total = UpdateTransferPolicy.resolvedTotal(plan.totalBytes, total)
                    prefs.edit().putString("update-state", "downloading").putLong("update-total", total).putLong("update-bytes", part.length()).apply()
                    RandomAccessFile(part, "rw").use { file ->
                        val writeOffset = part.length()
                        if (writeOffset != plan.writeOffset) error("续传位置发生变化，请重新开始下载")
                        file.seek(writeOffset)
                        var lastProgressAt = SystemClock.elapsedRealtime()
                        // Save each successful socket read before a later read can fail.
                        request.inputStream.use { input ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                val transferState = prefs.getString("update-state", "")
                                if (transferState == "paused") {
                                    prefs.edit().putLong("update-bytes", file.filePointer).apply()
                                    return
                                }
                                if (transferState == "queued") prefs.edit().putString("update-state", "downloading").apply()
                                val read = input.read(buffer)
                                if (read < 0) break
                                file.write(buffer, 0, read)
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastDiagnosticAt >= 10_000L) {
                                    val windowMs = now - lastDiagnosticAt
                                    val windowBytes = file.filePointer - lastDiagnosticBytes
                                    MediaNetworkDiagnostics.logProgress(
                                        this@UpdateTransferService,
                                        "app-update-download",
                                        url,
                                        windowBytes * 1_000L / windowMs,
                                        windowBytes
                                    )
                                    lastDiagnosticAt = now
                                    lastDiagnosticBytes = file.filePointer
                                }
                                if (UpdateTransferPolicy.shouldPublishProgress(now, lastProgressAt)) {
                                    publishProgress(prefs, file.filePointer, total)
                                    lastProgressAt = now
                                }
                            }
                        }
                        publishProgress(prefs, file.filePointer, total)
                    }
                    if (total > 0L && part.length() != total) throw EOFException("下载暂时中断，已保存 ${formatBytes(part.length())}，将继续续传")
                    completed = true
                    MediaNetworkDiagnostics.logComplete(
                        this,
                        "app-update-download",
                        url,
                        part.length(),
                        SystemClock.elapsedRealtime() - requestStartedAt
                    )
                } catch (e: Exception) {
                    val retryable = when (e) {
                        is RetryableUpdateHttpException -> e.retryable
                        else -> MediaTransferRetry.isTransient(e)
                    }
                    if (e is IOException) {
                        MediaNetworkDiagnostics.logFailure(this, "app-update-download", url, e, attempt + 1)
                    }
                    if (!retryable) throw e
                    retryDelay = MediaTransferRetry.delayMs(attempt++, (e as? RetryableUpdateHttpException)?.retryAfter) ?: throw e
                    prefs.edit().putLong("update-bytes", part.length()).apply()
                    getSystemService(NotificationManager::class.java).notify(41, notification("网络波动，${retryDelay / 1_000L} 秒后从已下载位置继续更新"))
                } finally {
                    request.disconnect()
                    if (connection === request) connection = null
                }
                val retryAt = SystemClock.elapsedRealtime() + retryDelay
                while (retryDelay > 0L) {
                    if (prefs.getString("update-state", "") == "paused") return
                    SystemClock.sleep(minOf(retryDelay, 250L))
                    retryDelay = retryAt - SystemClock.elapsedRealtime()
                }
            }
            if (total > 0L && part.length() != total) error("下载内容不完整，已保留部分文件，可继续更新")
            runCatching { validateInstaller(part, prefs.getString("update-version", null).orEmpty(), prefs.getString("update-sha256", null)) }
                .onFailure { part.delete() }
                .getOrThrow()
            if (target.exists()) target.delete()
            check(part.renameTo(target)) { "无法保存更新安装包" }
            prefs.edit().putLong("update-bytes", target.length()).putLong("update-total", target.length())
                .putString("pending-update-apk", target.absolutePath).putString("update-state", "ready").apply()
            val launch = packageManager.getLaunchIntentForPackage(packageName)
            val pending = launch?.let { PendingIntent.getActivity(this, 42, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
            getSystemService(NotificationManager::class.java).notify(42, NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("更新包已下载完成")
                .setContentText("点击打开系统安装确认").setContentIntent(pending).setAutoCancel(true).setOngoing(false).build())
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            if (prefs.getString("update-state", "") != "paused") prefs.edit().putString("update-state", "failed").apply()
            val failedUrl = prefs.getString("update-url", null).orEmpty()
            if (failedUrl.isNotBlank()) MediaNetworkDiagnostics.logFailure(this, "app-update-terminal", failedUrl, e)
            getSystemService(NotificationManager::class.java).notify(41, notification("更新下载中断：${e.localizedMessage ?: "网络错误"}；可继续更新"))
        } finally {
            connection?.disconnect(); connection = null; running.set(false); stopSelf(startId)
        }
    }

    private fun validateInstaller(apk: File, expectedVersion: String, expectedSha256: String?) {
        val info = packageManager.getPackageArchiveInfo(apk.absolutePath, 0) ?: error("下载文件不是完整有效的 Android 安装包；可继续重试下载")
        require(info.packageName == packageName) { "安装包与当前应用不匹配" }
        require(expectedVersion.isBlank() || info.versionName?.removePrefix("v") == expectedVersion.removePrefix("v")) { "安装包版本与更新信息不匹配" }
        if (UpdateTransferPolicy.isSha256(expectedSha256)) {
            val digest = MessageDigest.getInstance("SHA-256")
            apk.inputStream().buffered().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            require(actual.equals(expectedSha256, ignoreCase = true)) { "安装包完整性校验失败，请重试下载" }
        }
    }

    private class RetryableUpdateHttpException(
        message: String,
        val retryable: Boolean,
        val retryAfter: String? = null
    ) : IOException(message)

    private fun publishProgress(prefs: android.content.SharedPreferences, bytes: Long, total: Long) {
        prefs.edit().putLong("update-bytes", bytes).apply()
        getSystemService(NotificationManager::class.java).notify(
            41,
            notification("\u6b63\u5728\u4e0b\u8f7d\u66f4\u65b0\uff1a${formatBytes(bytes)}${if (total > 0) " / ${formatBytes(total)}" else ""}")
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "软件更新", NotificationManager.IMPORTANCE_LOW))
    }
    private fun notification(text: String): Notification = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("OmniPlayer 更新").setContentText(text)
        .setOngoing(true).setOnlyAlertOnce(true).build()
    private fun formatBytes(value: Long): String = if (value >= 1024L * 1024) "%.1f MB".format(value / (1024.0 * 1024)) else "$value B"
}
