package com.omniplayer.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.omniplayer.live.model.IptvSource
import com.omniplayer.live.source.IptvM3uParser
import com.omniplayer.live.source.IptvSubscriptionMirror
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IptvRefreshService : Service() {
    private data class FetchedSubscription(val url: String, val body: String, val usedMirror: Boolean)

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshJobs = mutableMapOf<String, Job>()
    private val activeRequestIds = mutableMapOf<String, Long>()
    private val activeWakeLocks = mutableMapOf<String, PowerManager.WakeLock>()
    private val sourceNames = mutableMapOf<String, String>()
    private val sourceNotificationIds = mutableMapOf<String, Int>()
    private val stateLock = Any()
    private var nextSourceNotificationId = NOTIFICATION_ID + 1
    @Volatile private var latestStartId = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val requestId = intent?.getLongExtra(EXTRA_REQUEST_ID, 0L) ?: 0L
        val sourceName = intent?.getStringExtra(EXTRA_SOURCE_NAME).orEmpty()
        val sourceUrl = intent?.getStringExtra(EXTRA_SOURCE_URL).orEmpty()
        val optimizeChannelList = intent?.getBooleanExtra(
            EXTRA_OPTIMIZE_CHANNEL_LIST,
            IptvStore.optimizeChannelListOnRefresh(this)
        ) ?: IptvStore.optimizeChannelListOnRefresh(this)
        if (requestId == 0L || sourceUrl.isBlank()) {
            synchronized(stateLock) { if (refreshJobs.isEmpty()) stopSelfResult(startId) }
            return START_NOT_STICKY
        }

        val source = IptvSource(sourceName, sourceUrl, optimizeChannelList)
        IptvRefreshController.restoreRunningRequest(requestId, source)
        if (synchronized(stateLock) { activeRequestIds[sourceUrl] == requestId && refreshJobs[sourceUrl]?.isActive == true }) {
            return START_REDELIVER_INTENT
        }

        val replacedJob = synchronized(stateLock) {
            sourceNames[sourceUrl] = sourceName
            activeRequestIds[sourceUrl] = requestId
            refreshJobs.remove(sourceUrl)
        }
        replacedJob?.cancel()
        synchronized(stateLock) { activeWakeLocks.remove(sourceUrl) }?.let { if (it.isHeld) it.release() }
        val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            .apply {
                setReferenceCounted(false)
                acquire()
            }

        synchronized(stateLock) { activeWakeLocks[sourceUrl] = wakeLock }
        val refreshJob = serviceScope.launch(start = CoroutineStart.LAZY) {
            val cachedChannels = withContext(Dispatchers.IO) {
                IptvStore.cachedPlaylist(this@IptvRefreshService, sourceUrl)
                    .filter(IptvStore::isValidChannel)
            }
            val cachedRefreshTime = IptvStore.playlistRefresh(this@IptvRefreshService, sourceUrl)
            var fallbackNotice = ""
            var remoteDownloadFailed = false
            try {
                IptvRefreshController.progress(requestId, "连接直播源", 0, 0)
                getSystemService(NotificationManager::class.java)
                    .notify(notificationIdFor(sourceUrl), notification(sourceName, "连接直播源", 0, 0))

                val downloaded = runCatching {
                    fetchSubscriptionWithRetry(sourceUrl)
                }.getOrElse { failure ->
                    if (failure is CancellationException) throw failure
                    null
                }
                var downloadedBody = downloaded?.body
                remoteDownloadFailed = downloadedBody == null
                var bodyBaseUrl = downloaded?.url ?: sourceUrl
                val cachedBody = withContext(Dispatchers.IO) {
                    IptvStore.cachedSubscriptionSnapshot(this@IptvRefreshService, sourceUrl)
                }
                IptvRefreshController.progress(requestId, "解析订阅", 0, 0)

                var body = downloadedBody
                var candidates = try {
                    downloadedBody?.let { content ->
                        withContext(Dispatchers.Default) {
                            IptvStore.parseM3u(content, sourceName, includeDisabledAlternatives = optimizeChannelList)
                        }
                    }.orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                if (downloaded?.usedMirror == true && candidates.isNotEmpty()) {
                    fallbackNotice = "原订阅地址不可用，已从同一仓库的 jsDelivr 镜像更新。"
                    IptvRefreshController.notice(requestId, fallbackNotice)
                }
                if (candidates.isEmpty() && downloaded != null && !downloaded.usedMirror) {
                    val mirrorUrl = IptvSubscriptionMirror.candidateFor(sourceUrl)
                    if (mirrorUrl != null) {
                        val mirrored: String? = try {
                            fetchUrlWithRetry(mirrorUrl)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        val mirroredCandidates = try {
                            mirrored?.let { content ->
                                withContext(Dispatchers.Default) {
                                    IptvStore.parseM3u(content, sourceName, includeDisabledAlternatives = optimizeChannelList)
                                }
                            }.orEmpty()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            emptyList()
                        }
                        if (mirrored != null && mirroredCandidates.isNotEmpty()) {
                            downloadedBody = mirrored
                            body = mirrored
                            bodyBaseUrl = mirrorUrl
                            candidates = mirroredCandidates
                            remoteDownloadFailed = false
                            fallbackNotice = "原订阅内容无法解析，已从同一仓库的 jsDelivr 镜像更新。"
                            IptvRefreshController.notice(requestId, fallbackNotice)
                        }
                    }
                }
                if (candidates.isEmpty() && cachedBody != null) {
                    val cachedCandidates = withContext(Dispatchers.Default) {
                        IptvStore.parseM3u(cachedBody, sourceName, includeDisabledAlternatives = optimizeChannelList)
                    }
                    if (cachedCandidates.isNotEmpty()) {
                        body = cachedBody
                        bodyBaseUrl = sourceUrl
                        candidates = cachedCandidates
                        fallbackNotice = if (downloadedBody == null) {
                            "远程订阅获取失败，已使用上次成功下载的订阅文件重新刷新频道。"
                        } else {
                            "远程订阅内容无法解析，已改用上次成功下载的订阅文件刷新频道。"
                        }
                        IptvRefreshController.notice(requestId, fallbackNotice)
                    }
                }
                if (candidates.isEmpty()) {
                    throw IllegalStateException("订阅中没有可识别的频道")
                }
                IptvStore.savePlaylistEpgUrl(
                    this@IptvRefreshService,
                    sourceUrl,
                    body?.let { IptvM3uParser.extractEpgUrls(it, bodyBaseUrl).joinToString("\n") }.orEmpty()
                )
                if (downloadedBody != null && body == downloadedBody) {
                    withContext(Dispatchers.IO) {
                        IptvStore.cacheSubscriptionSnapshot(this@IptvRefreshService, sourceUrl, downloadedBody)
                    }
                }

                val parsed = if (optimizeChannelList) {
                    val probeStartedAt = SystemClock.elapsedRealtime()
                    var lastNotificationUpdate = 0
                    val ranked = IptvPlaylistRepository.rankReachableCandidates(candidates) { checked, total ->
                        IptvRefreshController.progress(requestId, "检测直播源", checked, total)
                        if (checked - lastNotificationUpdate >= NOTIFICATION_UPDATE_STEP || checked == total) {
                            lastNotificationUpdate = checked
                            getSystemService(NotificationManager::class.java)
                                .notify(notificationIdFor(sourceUrl), notification(sourceName, "检测直播源", checked, total))
                        }
                    }
                    Log.i(
                        TAG,
                        "probe-complete source=${com.omniplayer.core.media.MediaNetworkDiagnostics.host(sourceUrl)} candidates=${candidates.size} elapsedMs=${SystemClock.elapsedRealtime() - probeStartedAt}"
                    )
                    IptvPlaylistRepository.selectFastestFromRanked(ranked)
                } else {
                    IptvRefreshController.progress(requestId, "读取频道列表", candidates.size, candidates.size)
                    candidates
                }
                if (parsed.isEmpty()) {
                    throw IllegalStateException("本次刷新没有找到可连接的频道")
                }
                if (optimizeChannelList && cachedChannels.isNotEmpty()) {
                    val expectedChannels = IptvPlaylistRepository.uniqueChannelGroupCount(candidates)
                    if (expectedChannels > 0 && parsed.size * 10 < expectedChannels) {
                        throw IllegalStateException("本次仅校验出 ${parsed.size}/$expectedChannels 个频道，结果过少")
                    }
                }

                withContext(Dispatchers.IO) {
                    IptvStore.migrateKnownFavorites(this@IptvRefreshService, parsed)
                    IptvStore.savePlaylist(this@IptvRefreshService, sourceUrl, parsed)
                }
                val refreshedAt = System.currentTimeMillis()
                IptvStore.savePlaylistRefresh(this@IptvRefreshService, sourceUrl, refreshedAt)
                IptvRefreshController.complete(requestId, parsed, refreshedAt, fallbackNotice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (cachedChannels.isNotEmpty()) {
                    val sourceMessage = if (remoteDownloadFailed) "远程订阅获取失败；" else ""
                    val message = "${sourceMessage}本次频道刷新失败（${failure.localizedMessage ?: "网络或数据错误"}），已显示上次成功刷新的频道和分类；旧列表未覆盖。"
                    IptvRefreshController.complete(requestId, cachedChannels, cachedRefreshTime, message)
                } else {
                    IptvRefreshController.fail(
                        requestId,
                        "直播源加载失败：${failure.localizedMessage ?: "网络错误"}"
                    )
                }
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                synchronized(stateLock) {
                    if (activeRequestIds[sourceUrl] == requestId) {
                        refreshJobs.remove(sourceUrl)
                        activeRequestIds.remove(sourceUrl)
                        activeWakeLocks.remove(sourceUrl)
                        sourceNames.remove(sourceUrl)
                        getSystemService(NotificationManager::class.java).cancel(sourceNotificationIds.remove(sourceUrl) ?: NOTIFICATION_ID)
                        if (refreshJobs.isEmpty()) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelfResult(latestStartId)
                        } else {
                            getSystemService(NotificationManager::class.java).notify(
                                NOTIFICATION_ID,
                                notification(sourceNames.values.firstOrNull().orEmpty(), "正在刷新", 0, 0)
                            )
                        }
                    }
                }
            }
        }
        synchronized(stateLock) {
            sourceNames[sourceUrl] = sourceName
            refreshJobs[sourceUrl] = refreshJob
            if (refreshJobs.size == 1) startForeground(NOTIFICATION_ID, notification(sourceName, "连接直播源", 0, 0))
            else getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                notification(sourceName, "正在刷新 ${refreshJobs.size} 个直播源", 0, 0)
            )
            getSystemService(NotificationManager::class.java)
                .notify(notificationIdFor(sourceUrl), notification(sourceName, "连接直播源", 0, 0))
        }
        refreshJob.start()
        return START_REDELIVER_INTENT
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun fetchSubscriptionWithRetry(sourceUrl: String): FetchedSubscription {
        try {
            return FetchedSubscription(sourceUrl, fetchUrlWithRetry(sourceUrl), usedMirror = false)
        } catch (failure: CancellationException) {
            throw failure
        } catch (originalFailure: Exception) {
            val mirrorUrl = IptvSubscriptionMirror.candidateFor(sourceUrl) ?: throw originalFailure
            try {
                return FetchedSubscription(mirrorUrl, fetchUrlWithRetry(mirrorUrl), usedMirror = true)
            } catch (mirrorFailure: CancellationException) {
                throw mirrorFailure
            } catch (mirrorFailure: Exception) {
                mirrorFailure.addSuppressed(originalFailure)
                throw mirrorFailure
            }
        }
    }

    private suspend fun fetchUrlWithRetry(sourceUrl: String): String {
        var attempt = 0
        while (true) {
            try {
                return IptvPlaylistRepository.fetch(sourceUrl, this)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (attempt >= MAX_SUBSCRIPTION_RETRIES || !IptvRefreshRetryPolicy.isRetryable(failure)) throw failure
                kotlinx.coroutines.delay(SUBSCRIPTION_RETRY_DELAY_MS)
                attempt++
            }
        }
    }

    override fun onDestroy() {
        synchronized(stateLock) {
            refreshJobs.values.forEach(Job::cancel)
            refreshJobs.clear()
            activeRequestIds.clear()
            activeWakeLocks.values.forEach { if (it.isHeld) it.release() }
            activeWakeLocks.clear()
            sourceNames.clear()
            sourceNotificationIds.clear()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun notification(sourceName: String, phase: String, checked: Int, total: Int): Notification {
        val openIntent = Intent(this, IptvActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val detail = if (total > 0) "$phase $checked/$total" else phase
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("正在刷新电视直播源")
            .setContentText("$sourceName · $detail")
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(total, checked, total == 0)
            .build()
    }

    private fun notificationIdFor(sourceUrl: String): Int = synchronized(stateLock) {
        sourceNotificationIds.getOrPut(sourceUrl) { nextSourceNotificationId++ }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "电视直播源刷新",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        private const val TAG = "IptvRefresh"
        internal const val EXTRA_REQUEST_ID = "iptv-refresh-request-id"
        internal const val EXTRA_SOURCE_NAME = "iptv-refresh-source-name"
        internal const val EXTRA_SOURCE_URL = "iptv-refresh-source-url"
        internal const val EXTRA_OPTIMIZE_CHANNEL_LIST = "iptv-refresh-optimize-channel-list"
        private const val CHANNEL_ID = "iptv-refresh"
        private const val NOTIFICATION_ID = 4901
        private const val NOTIFICATION_UPDATE_STEP = 32
        private const val WAKE_LOCK_TAG = "OmniPlayer:IptvRefresh"
        private const val MAX_SUBSCRIPTION_RETRIES = 1
        private const val SUBSCRIPTION_RETRY_DELAY_MS = 800L
    }
}

internal object IptvRefreshRetryPolicy {
    fun isRetryable(error: Throwable): Boolean {
        val status = Regex("HTTP (\\d{3})", RegexOption.IGNORE_CASE)
            .find(error.message.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (status != null) return status == 408 || status == 429 || status >= 500
        return generateSequence(error) { it.cause }.any {
            it is java.net.SocketTimeoutException || it is java.net.SocketException ||
                it is java.net.ConnectException || it is java.net.UnknownHostException ||
                it is java.io.EOFException
        }
    }
}
