package com.omniplayer.movie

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Runs a user-requested full source check independently of the settings screen. */
class MovieSourceRefreshService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        // A process death can leave the last persisted UI indicator stale.
        getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit().putBoolean(STATE_RUNNING, false).apply()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "影视接口源检查", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification("准备检查接口源"))
        if (refreshJob?.isActive == true) return START_REDELIVER_INTENT

        getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit().putBoolean(STATE_RUNNING, true).apply()
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OmniPlayer:MovieSourceRefresh")
            .apply { setReferenceCounted(false); acquire() }
        refreshJob = serviceScope.launch {
            try {
                val sources = MovieSources.load(this@MovieSourceRefreshService)
                val recentSearchQueries = MovieLibrary.searchHistory(this@MovieSourceRefreshService).take(2)
                var completed = 0
                val checkSlots = Semaphore(SOURCE_CHECK_CONCURRENCY)
                val checkResults = Channel<Pair<MovieSource, MovieSourceCheckResult>>(SOURCE_CHECK_CONCURRENCY)
                val checks = sources.map { source ->
                    launch(Dispatchers.IO) {
                        val result = checkSlots.withPermit {
                            try {
                                MovieCatalog.checkSource(source, this@MovieSourceRefreshService, recentSearchQueries)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                MovieSourceCheckResult(null, error.localizedMessage.orEmpty())
                            }
                        }
                        checkResults.send(source to result)
                    }
                }
                repeat(sources.size) {
                    val (source, result) = checkResults.receive()
                    val current = MovieSources.load(this@MovieSourceRefreshService)
                    if (current.any { it.id == source.id && it.url == source.url }) {
                        MovieSources.save(
                            this@MovieSourceRefreshService,
                            current.map {
                                if (it.id == source.id && it.url == source.url) {
                                    it.copy(
                                        enabled = MovieSourceRefreshPolicy.enabledAfterCheck(it.enabled, result.available),
                                        available = result.available,
                                        checkMessage = result.message
                                    )
                                } else it
                            }
                        )
                    }
                    completed++
                    getSystemService(NotificationManager::class.java).notify(
                        NOTIFICATION_ID,
                        notification("已检查 $completed/${sources.size} 个接口源：${source.name}")
                    )
                }
                checks.joinAll()
                checkResults.close()
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID,
                    notification("接口源检查完成：$completed/${sources.size}", ongoing = false)
                )
                stopForeground(STOP_FOREGROUND_DETACH)
            } finally {
                getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit().putBoolean(STATE_RUNNING, false).apply()
                wakeLock?.let { if (it.isHeld) it.release() }
                wakeLock = null
                stopSelf(startId)
            }
        }
        return START_REDELIVER_INTENT
    }

    private fun notification(message: String, ongoing: Boolean = true): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle("影视接口源检查")
        .setContentText(message)
        .setOngoing(ongoing)
        .setAutoCancel(!ongoing)
        .setOnlyAlertOnce(true)
        .build()

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "movie-source-refresh"
        private const val NOTIFICATION_ID = 7402
        private const val STATE_PREFS = "movie-source-refresh-state"
        private const val STATE_RUNNING = "running"
        private const val SOURCE_CHECK_CONCURRENCY = 2

        fun isRunning(context: Context): Boolean =
            context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).getBoolean(STATE_RUNNING, false)

        fun start(context: Context) {
            val intent = Intent(context, MovieSourceRefreshService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
