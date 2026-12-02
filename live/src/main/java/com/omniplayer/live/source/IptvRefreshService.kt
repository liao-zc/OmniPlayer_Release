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
import androidx.core.app.NotificationCompat
import com.omniplayer.live.model.IptvSource
import com.omniplayer.live.source.IptvPlaybackVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class IptvRefreshService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null
    private var activeRequestId = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requestId = intent?.getLongExtra(EXTRA_REQUEST_ID, 0L) ?: 0L
        val sourceName = intent?.getStringExtra(EXTRA_SOURCE_NAME).orEmpty()
        val sourceUrl = intent?.getStringExtra(EXTRA_SOURCE_URL).orEmpty()
        val optimizeChannelList = intent?.getBooleanExtra(
            EXTRA_OPTIMIZE_CHANNEL_LIST,
            IptvStore.optimizeChannelListOnRefresh(this)
        ) ?: IptvStore.optimizeChannelListOnRefresh(this)
        if (requestId == 0L || sourceUrl.isBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val source = IptvSource(sourceName, sourceUrl)
        IptvRefreshController.restoreRunningRequest(requestId, source)
        startForeground(NOTIFICATION_ID, notification(sourceName, "连接直播源", 0, 0))
        if (activeRequestId == requestId && refreshJob?.isActive == true) return START_REDELIVER_INTENT

        refreshJob?.cancel()
        activeRequestId = requestId
        val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            .apply {
                setReferenceCounted(false)
                acquire()
            }

        refreshJob = serviceScope.launch {
            try {
                IptvRefreshController.progress(requestId, "连接直播源", 0, 0)
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, notification(sourceName, "连接直播源", 0, 0))
                val body = IptvPlaylistRepository.fetch(sourceUrl)
                IptvRefreshController.progress(requestId, "解析订阅", 0, 0)
                val candidates = withContext(Dispatchers.Default) {
                    IptvStore.parseM3u(body, sourceName, includeDisabledAlternatives = optimizeChannelList)
                }
                if (candidates.isEmpty()) {
                    throw IllegalStateException("订阅中没有可识别的频道，已保留现有列表")
                }
                val parsed = if (optimizeChannelList) {
                    val previous = withContext(Dispatchers.IO) {
                        IptvStore.cachedPlaylist(this@IptvRefreshService, sourceUrl)
                            .filter(IptvStore::isValidChannel)
                    }
                    var lastNotificationUpdate = 0
                    val ranked = IptvPlaylistRepository.rankCandidatesForPlayback(candidates) { checked, total ->
                        IptvRefreshController.progress(requestId, "网络筛选", checked, total)
                        if (checked - lastNotificationUpdate >= NOTIFICATION_UPDATE_STEP || checked == total) {
                            lastNotificationUpdate = checked
                            getSystemService(NotificationManager::class.java)
                                .notify(NOTIFICATION_ID, notification(sourceName, "网络筛选", checked, total))
                        }
                    }
                    lastNotificationUpdate = 0
                    val report = IptvPlaybackVerifier.verify(
                        context = this@IptvRefreshService,
                        groups = ranked,
                        previous = previous
                    ) { checked, total ->
                        IptvRefreshController.progress(requestId, "播放器实播确认", checked, total)
                        if (checked - lastNotificationUpdate >= NOTIFICATION_UPDATE_STEP || checked == total) {
                            lastNotificationUpdate = checked
                            getSystemService(NotificationManager::class.java)
                                .notify(NOTIFICATION_ID, notification(sourceName, "播放器实播确认", checked, total))
                        }
                    }
                    report.confirmed + report.pending
                } else {
                    IptvRefreshController.progress(requestId, "信任源频道列表", candidates.size, candidates.size)
                    candidates
                }
                withContext(Dispatchers.IO) {
                    IptvStore.migrateKnownFavorites(this@IptvRefreshService, parsed)
                    IptvStore.savePlaylist(this@IptvRefreshService, sourceUrl, parsed)
                }
                val refreshedAt = System.currentTimeMillis()
                IptvStore.savePlaylistRefresh(this@IptvRefreshService, sourceUrl, refreshedAt)
                IptvRefreshController.complete(requestId, parsed, refreshedAt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                IptvRefreshController.fail(
                    requestId,
                    "直播源加载失败：${failure.localizedMessage ?: "网络错误"}"
                )
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                if (activeRequestId == requestId) {
                    refreshJob = null
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(startId)
                }
            }
        }
        return START_REDELIVER_INTENT
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        refreshJob?.cancel()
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
        internal const val EXTRA_REQUEST_ID = "iptv-refresh-request-id"
        internal const val EXTRA_SOURCE_NAME = "iptv-refresh-source-name"
        internal const val EXTRA_SOURCE_URL = "iptv-refresh-source-url"
        internal const val EXTRA_OPTIMIZE_CHANNEL_LIST = "iptv-refresh-optimize-channel-list"
        private const val CHANNEL_ID = "iptv-refresh"
        private const val NOTIFICATION_ID = 4901
        private const val NOTIFICATION_UPDATE_STEP = 32
        private const val WAKE_LOCK_TAG = "OmniPlayer:IptvRefresh"
    }
}
