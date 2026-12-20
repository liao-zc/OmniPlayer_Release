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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.ArrayDeque

internal data class MovieSourceRefreshRequest(val sourceId: String?) {
    companion object {
        const val ACTION_REFRESH_ALL = "com.omniplayer.movie.action.REFRESH_ALL"
        const val ACTION_REFRESH_SOURCE = "com.omniplayer.movie.action.REFRESH_SOURCE"

        fun fromIntent(action: String?, sourceId: String?): MovieSourceRefreshRequest? = when (action) {
            ACTION_REFRESH_ALL -> MovieSourceRefreshRequest(sourceId = null)
            ACTION_REFRESH_SOURCE -> sourceId?.takeIf(String::isNotBlank)?.let(::MovieSourceRefreshRequest)
            else -> null
        }
    }
}

/** Runs user-requested source checks independently of the settings screen. */
class MovieSourceRefreshService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestLock = Any()
    private val pendingRequests = ArrayDeque<MovieSourceRefreshRequest>()
    private var refreshJob: Job? = null
    private var activeRequest: MovieSourceRefreshRequest? = null
    private var latestStartId = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        setRunningRequests(emptySet())
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "\u5f71\u89c6\u63a5\u53e3\u6e90\u68c0\u67e5", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = MovieSourceRefreshRequest.fromIntent(
            intent?.action,
            intent?.getStringExtra(EXTRA_SOURCE_ID)
        ) ?: return START_NOT_STICKY

        synchronized(requestLock) {
            latestStartId = startId
            startForeground(NOTIFICATION_ID, notification("\u6b63\u5728\u51c6\u5907\u5237\u65b0"))
            pendingRequests.addLast(request)
            updateRunningRequestsLocked()
            if (refreshJob?.isActive != true) {
                acquireWakeLock()
                refreshJob = serviceScope.launch { drainRequests() }
            }
        }
        // An explicit settings action may continue after its screen closes. Never replay stale refreshes after process recreation.
        return START_NOT_STICKY
    }

    private suspend fun drainRequests() {
        while (true) {
            val request = synchronized(requestLock) {
                pendingRequests.pollFirst().also { next ->
                    activeRequest = next
                    updateRunningRequestsLocked()
                    if (next == null) refreshJob = null
                }
            } ?: break

            try {
                refresh(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID,
                    notification("\u63a5\u53e3\u6e90\u5237\u65b0\u5931\u8d25\uff1a${error.localizedMessage.orEmpty()}", ongoing = false)
                )
            } finally {
                synchronized(requestLock) {
                    activeRequest = null
                    updateRunningRequestsLocked()
                }
            }
        }

        synchronized(requestLock) {
            if (pendingRequests.isEmpty() && activeRequest == null) {
                refreshJob = null
                updateRunningRequestsLocked()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelfResult(latestStartId)
            }
        }
    }

    private suspend fun refresh(request: MovieSourceRefreshRequest) {
        val allSources = MovieSources.load(this)
        val sources = request.sourceId?.let { id -> allSources.filter { it.id == id } } ?: allSources
        if (sources.isEmpty()) {
            getSystemService(NotificationManager::class.java).notify(
                NOTIFICATION_ID,
                notification("\u6ca1\u6709\u627e\u5230\u9700\u8981\u5237\u65b0\u7684\u63a5\u53e3\u6e90", ongoing = false)
            )
            return
        }

        val recentSearchQueries = MovieLibrary.searchHistory(this).take(2)
        var completed = 0
        val checkSlots = Semaphore(SOURCE_CHECK_CONCURRENCY)
        coroutineScope {
            val results = kotlinx.coroutines.channels.Channel<Pair<MovieSource, MovieSourceCheckResult>>(SOURCE_CHECK_CONCURRENCY)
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
                    results.send(source to result)
                }
            }
            repeat(sources.size) {
                val (source, result) = results.receive()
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
                val label = if (request.sourceId == null) "\u5df2\u5237\u65b0 $completed/${sources.size}" else "\u6b63\u5728\u5237\u65b0"
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID,
                    notification("$label\uff1a${source.name}")
                )
            }
            checks.joinAll()
            results.close()
        }
        val finishedMessage = if (request.sourceId == null) {
            "\u5168\u90e8\u63a5\u53e3\u6e90\u5237\u65b0\u5b8c\u6210\uff1a$completed/${sources.size}"
        } else {
            "\u63a5\u53e3\u6e90\u5df2\u5237\u65b0\uff1a${sources.first().name}"
        }
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            notification(finishedMessage, ongoing = false)
        )
    }

    private fun updateRunningRequestsLocked() {
        val ids = buildSet {
            activeRequest?.let { add(it.sourceId ?: ALL_SOURCES_ID) }
            pendingRequests.forEach { add(it.sourceId ?: ALL_SOURCES_ID) }
        }
        setRunningRequests(ids)
    }

    private fun setRunningRequests(ids: Set<String>) {
        getSharedPreferences(STATE_PREFS, MODE_PRIVATE).edit()
            .putStringSet(STATE_REQUEST_IDS, ids)
            .putBoolean(STATE_RUNNING, ids.isNotEmpty())
            .apply()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OmniPlayer:MovieSourceRefresh")
            .apply { setReferenceCounted(false); acquire() }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun notification(message: String, ongoing: Boolean = true): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("\u5f71\u89c6\u63a5\u53e3\u6e90\u5237\u65b0")
            .setContentText(message)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .build()

    override fun onDestroy() {
        releaseWakeLock()
        setRunningRequests(emptySet())
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "movie-source-refresh"
        private const val NOTIFICATION_ID = 7402
        private const val STATE_PREFS = "movie-source-refresh-state"
        private const val STATE_RUNNING = "running"
        private const val STATE_REQUEST_IDS = "request-ids"
        private const val EXTRA_SOURCE_ID = "source-id"
        private const val ALL_SOURCES_ID = "*"
        private const val SOURCE_CHECK_CONCURRENCY = 2

        fun isRunning(context: Context): Boolean =
            context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).getBoolean(STATE_RUNNING, false)

        fun isRunning(context: Context, sourceId: String): Boolean =
            context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                .getStringSet(STATE_REQUEST_IDS, emptySet())
                .orEmpty()
                .let { ALL_SOURCES_ID in it || sourceId in it }

        fun isRefreshingAll(context: Context): Boolean =
            context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                .getStringSet(STATE_REQUEST_IDS, emptySet())
                .orEmpty()
                .contains(ALL_SOURCES_ID)

        fun start(context: Context) = startService(
            context,
            Intent(context, MovieSourceRefreshService::class.java)
                .setAction(MovieSourceRefreshRequest.ACTION_REFRESH_ALL)
        )

        fun startSource(context: Context, sourceId: String) = startService(
            context,
            Intent(context, MovieSourceRefreshService::class.java)
                .setAction(MovieSourceRefreshRequest.ACTION_REFRESH_SOURCE)
                .putExtra(EXTRA_SOURCE_ID, sourceId)
        )

        private fun startService(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
