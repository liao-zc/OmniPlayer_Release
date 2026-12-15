package com.omniplayer.magnet

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.omniplayer.core.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps user-requested search engine checks alive when the settings screen closes. */
class SearchEngineRefreshService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit().putBoolean(STATE_RUNNING, false).apply()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "搜索引擎刷新", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification("准备刷新搜索引擎"))
        if (refreshJob?.isActive == true) return START_NOT_STICKY

        getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit().putBoolean(STATE_RUNNING, true).apply()
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OmniPlayer:SearchEngineRefresh")
            .apply { setReferenceCounted(false); acquire() }

        refreshJob = serviceScope.launch {
            try {
                val initial = SearchEngineStore.load(this@SearchEngineRefreshService)
                val queries = HistoryStore.read(this@SearchEngineRefreshService, "搜索").map { it.title }
                initial.forEachIndexed { index, engine ->
                    val result = try {
                        withContext(Dispatchers.IO) { SearchEngineAvailability.check(engine, queries) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        SearchEngineCheckResult(null, "检查失败，保留当前状态：${error.javaClass.simpleName}")
                    }

                    val current = SearchEngineStore.load(this@SearchEngineRefreshService)
                    val matching = current.firstOrNull {
                        it.homepage == engine.homepage && it.queryUrl == engine.queryUrl && it.name == engine.name
                    }
                    if (matching != null) {
                        val checked = matching.copy(
                            enabled = SearchEngineRefreshPolicy.enabledAfterCheck(matching.enabled, result.available),
                            available = result.available,
                            checkMessage = result.message
                        )
                        val updated = current.map { if (it == matching) checked else it }
                        val preferred = SettingsStore.prefs(this@SearchEngineRefreshService)
                            .getString("search-name", null)
                        val selected = updated.firstOrNull { it.name == preferred && it.enabled && it.available != false }
                            ?: updated.firstOrNull { it.enabled && it.available != false }
                            ?: updated.first()
                        SearchEngineStore.save(this@SearchEngineRefreshService, updated, selected.name)
                    }

                    getSystemService(NotificationManager::class.java).notify(
                        NOTIFICATION_ID,
                        notification("已检查 ${index + 1}/${initial.size} 个搜索引擎")
                    )
                }
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID,
                    notification("搜索引擎刷新完成：${initial.size} 个", ongoing = false)
                )
                stopForeground(STOP_FOREGROUND_DETACH)
            } finally {
                getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit().putBoolean(STATE_RUNNING, false).apply()
                wakeLock?.let { if (it.isHeld) it.release() }
                wakeLock = null
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(message: String, ongoing: Boolean = true): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("搜索引擎刷新")
            .setContentText(message)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .build()

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        if (refreshJob?.isActive == true) {
            getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit().putBoolean(STATE_RUNNING, false).apply()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "search-engine-refresh"
        private const val NOTIFICATION_ID = 7403
        private const val STATE_PREFS = "search-engine-refresh-state"
        private const val STATE_RUNNING = "running"

        fun isRunning(context: Context): Boolean =
            context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).getBoolean(STATE_RUNNING, false)

        fun start(context: Context) {
            val intent = Intent(context, SearchEngineRefreshService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
