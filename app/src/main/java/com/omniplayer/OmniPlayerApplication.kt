package com.omniplayer

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.UserDataBackup
import com.omniplayer.core.AppUpdater
import com.omniplayer.core.media.PlaybackGateway
import com.omniplayer.core.media.PlaybackGatewayRegistry
import com.omniplayer.core.media.PlaybackProgressGatewayRegistry
import com.omniplayer.core.media.PlaybackPositionGatewayRegistry
import com.omniplayer.core.media.MediaDownloadGateway
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadRequest
import com.omniplayer.core.media.MediaDownloadTask
import com.omniplayer.core.media.PlaybackLibraryGateway
import com.omniplayer.core.media.PlaybackLibraryGatewayRegistry
import com.omniplayer.core.media.PlaybackLibraryEntry
import com.omniplayer.network.NetworkLibrary
import com.omniplayer.network.model.NetworkRecord
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.network.NetworkScriptLoader
import com.omniplayer.network.NetworkPlayerActivity
import com.omniplayer.network.NetworkDownloads
import com.omniplayer.network.model.NetworkVideo
import com.omniplayer.movie.MovieLibrary
import org.json.JSONObject
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

class OmniPlayerApplication : Application(), Application.ActivityLifecycleCallbacks {
    private val storageDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "omni-storage-maintenance").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val backgroundScope = CoroutineScope(SupervisorJob() + storageDispatcher)
    private val storageBootstrap = CompletableDeferred<Unit>()
    private var startedActivities = 0

    suspend fun awaitStorageBootstrap() = storageBootstrap.await()

    override fun onCreate() {
        super.onCreate()
        clearStaleWebViewProxy()
        com.omniplayer.core.FeatureCacheRegistry.register(com.omniplayer.magnet.MagnetFeatureCacheHandler)
        com.omniplayer.core.FeatureCacheRegistry.register(com.omniplayer.live.LiveFeatureCacheHandler)
        com.omniplayer.core.FeatureCacheRegistry.register(com.omniplayer.network.MediaFeatureCacheHandler("movie"))
        com.omniplayer.core.FeatureCacheRegistry.register(com.omniplayer.network.MediaFeatureCacheHandler("network"))
        com.omniplayer.network.NetworkSites.initialize(this)
        com.omniplayer.network.NetworkParseSources.initialize(this)
        PlaybackGatewayRegistry.register(PlaybackGateway { context, request ->
            context.startActivity(Intent(context, NetworkPlayerActivity::class.java)
                .putExtra(NetworkPlayerActivity.EXTRA_URL, request.url)
                .putExtra(NetworkPlayerActivity.EXTRA_TITLE, request.title)
                .putExtra(NetworkPlayerActivity.EXTRA_SERIES_TITLE, request.seriesTitle)
                .putExtra(NetworkPlayerActivity.EXTRA_SITE, request.sourceName)
                .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, request.sourceId)
                .putExtra(NetworkPlayerActivity.EXTRA_POSTER, request.poster)
                .putExtra(NetworkPlayerActivity.EXTRA_POSITION, request.positionMs)
                .putExtra(NetworkPlayerActivity.EXTRA_ORIGIN, request.headers["Origin"].orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_ACCEPT, request.headers["Accept"].orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_ACCEPT_LANGUAGE, request.headers["Accept-Language"].orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_USER_AGENT, request.headers["User-Agent"].orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_COOKIE, request.headers["Cookie"].orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_REFERER, request.headers["Referer"].orEmpty())
                .putExtra(NetworkPlayerActivity.EXTRA_HEADERS, JSONObject(request.headers).toString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })
        PlaybackProgressGatewayRegistry.register { context, sourceId, url, positionMs, durationMs ->
            if (sourceId == "movie-cms") MovieLibrary.updateProgress(context, url, positionMs, durationMs)
        }
        PlaybackPositionGatewayRegistry.register { context, sourceId, url ->
            if (sourceId == "movie-cms") MovieLibrary.history(context)
                .firstOrNull { it.url == url || it.id == url }?.positionMs ?: 0L
            else 0L
        }
        PlaybackLibraryGatewayRegistry.register(object : PlaybackLibraryGateway {
            override fun isFavorite(context: android.content.Context, sourceId: String, entry: PlaybackLibraryEntry): Boolean =
                if (sourceId == "movie-cms") MovieLibrary.favorites(context).any { it.url == entry.url || it.id == entry.id }
                else NetworkLibrary.favorites(context).any { it.url == entry.url || it.id == entry.id }

            override fun toggleFavorite(context: android.content.Context, sourceId: String, entry: PlaybackLibraryEntry): Boolean {
                val exists = isFavorite(context, sourceId, entry)
                if (sourceId == "movie-cms") {
                    val records = MovieLibrary.favorites(context)
                    if (exists) records.filter { it.url == entry.url || it.id == entry.id }
                        .forEach { MovieLibrary.remove(context, MovieLibrary.FAVORITES_KEY, it.recordKey) }
                    else MovieLibrary.addFavorite(context, com.omniplayer.movie.MovieRecord(
                        entry.id, entry.title, entry.url, entry.sourceName, entry.poster, entry.positionMs,
                        entry.durationMs, provider = null, headers = entry.headers
                    ))
                } else {
                    val records = NetworkLibrary.favorites(context)
                    if (exists) records.filter { it.url == entry.url || it.id == entry.id }
                        .forEach { NetworkLibrary.remove(context, NetworkLibrary.FAVORITES_KEY, it.id) }
                    else NetworkLibrary.addFavorite(context, NetworkRecord(
                        entry.id, entry.title, entry.url, entry.sourceName, entry.poster, entry.positionMs, entry.durationMs
                    ))
                }
                return !exists
            }

            override fun addToPlaylist(context: android.content.Context, sourceId: String, entry: PlaybackLibraryEntry) {
                if (sourceId == "movie-cms") MovieLibrary.addToPlaylist(context, com.omniplayer.movie.MovieRecord(
                    entry.id, entry.title, entry.url, entry.sourceName, entry.poster, entry.positionMs,
                    entry.durationMs, provider = null, headers = entry.headers
                )) else NetworkLibrary.addToPlaylist(context, NetworkRecord(
                    entry.id, entry.title, entry.url, entry.sourceName, entry.poster, entry.positionMs, entry.durationMs
                ))
            }

            override fun playlist(context: android.content.Context, sourceId: String): List<PlaybackLibraryEntry> =
                if (sourceId == "movie-cms") MovieLibrary.playlist(context).map { row -> PlaybackLibraryEntry(
                    row.id, row.title, row.url, row.sourceName, row.poster, row.positionMs, row.durationMs, row.headers
                ) } else NetworkLibrary.playlist(context).map { row -> PlaybackLibraryEntry(
                    row.id, row.title, row.url, row.siteName, row.poster, row.positionMs, row.durationMs
                ) }
        })
        MediaDownloadGatewayRegistry.register(object : MediaDownloadGateway {
            override fun enqueue(context: android.content.Context, request: MediaDownloadRequest): String {
                val taskId = NetworkDownloads.enqueue(
                    context,
                    NetworkVideo(request.id, request.title, request.url, mediaUrl = request.url, siteId = "movie-cms"),
                    request.sourceName,
                    headers = request.headers,
                    category = request.group
                )
                if (request.group == "movie") MovieLibrary.addDownloadHistory(context, com.omniplayer.movie.MovieRecord(
                    request.id, request.title, request.url, request.sourceName, provider = null, headers = request.headers
                ))
                return taskId
            }

            override fun resumePending(context: android.content.Context, group: String) {
                if (group == "movie") {
                    NetworkDownloads.list(context).filter { it.category == group && !hasMovieDownloadRecord(context, it) }
                        .filter { it.status in setOf("queued", "downloading") }
                        .forEach { NetworkDownloads.pause(context, it.id) }
                }
                NetworkDownloads.resumePending(context, group)
            }

            override fun tasks(context: android.content.Context, group: String): List<MediaDownloadTask> =
                NetworkDownloads.list(context).filter { it.category == group }
                    .filter { group != "movie" || hasMovieDownloadRecord(context, it) }
                    .map { it.toMediaDownloadTask() }

            override fun trash(context: android.content.Context, group: String): List<MediaDownloadTask> =
                NetworkDownloads.trash(context).filter { it.category == group }
                    .map { it.toMediaDownloadTask() }

            override fun pause(context: android.content.Context, id: String) = NetworkDownloads.pause(context, id)
            override fun resume(context: android.content.Context, id: String) = NetworkDownloads.resume(context, id)
            override fun delete(context: android.content.Context, id: String, removeFile: Boolean) = NetworkDownloads.delete(context, id, removeFile)
            override fun restore(context: android.content.Context, id: String) = NetworkDownloads.restore(context, id)
            override fun purge(context: android.content.Context, id: String) = NetworkDownloads.purgeTrash(context, id)

            override fun emptyTrash(context: android.content.Context, group: String) {
                NetworkDownloads.trash(context).filter { it.category == group }.forEach { NetworkDownloads.purgeTrash(context, it.id) }
            }

            override fun open(context: android.content.Context, id: String): Boolean {
                val task = NetworkDownloads.list(context).firstOrNull { it.id == id && it.category == "movie" } ?: return false
                val intent = Intent(context, NetworkPlayerActivity::class.java)
                    .putExtra(NetworkPlayerActivity.EXTRA_TITLE, task.title)
                    .putExtra(NetworkPlayerActivity.EXTRA_SITE, task.siteName)
                    .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "movie-cms")
                    .putExtra(NetworkPlayerActivity.EXTRA_HEADERS, JSONObject(task.headers).toString())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (task.status == "completed" && task.path.startsWith("network-cache://")) {
                    intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.url)
                        .putExtra(NetworkPlayerActivity.EXTRA_OFFLINE_CACHE_TASK_ID, task.id)
                        .putExtra(NetworkPlayerActivity.EXTRA_OFFLINE_CACHE_ROOT, task.rootPath)
                } else if (task.status == "completed") {
                    intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.path)
                        .putExtra(NetworkPlayerActivity.EXTRA_LOCAL, true)
                } else {
                    intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.url)
                }
                context.startActivity(intent)
                return true
            }
        })
        // Load libtorrent before LibVLC. Both native engines include OpenSSL;
        // fixing symbol resolution order avoids allocator mismatches when a
        // torrent session starts after local video playback.
        runCatching { System.loadLibrary("torrent4j") }
            .onFailure { android.util.Log.e("OmniPlayer", "Could not preload libtorrent", it) }
        // SharedPreferences may be loaded and cached as soon as the first
        // Activity asks for them. Restore these small XML files before that;
        // large imported font/playlist files and directory moves stay async.
        runCatching { UserDataBackup.restorePreferencesIfNeeded(this) }
            .onFailure { android.util.Log.e("OmniPlayer", "Preference restore failed", it) }
        NetworkScriptLoader.preload(this)
        registerActivityLifecycleCallbacks(this)
        // Directory migration may hash and copy large downloads if renameTo is
        // rejected by scoped storage. Never do that before the first frame.
        backgroundScope.launch {
            try {
                UserDataBackup.restoreIfNeeded(this@OmniPlayerApplication)
                AppUpdater.migrateLegacyUpdateDirectory(this@OmniPlayerApplication)
                AppUpdater.reconcileMissingUpdateArtifact(this@OmniPlayerApplication)
                SettingsStore.root(this@OmniPlayerApplication, download = true)
                SettingsStore.root(this@OmniPlayerApplication, download = false)
                NetworkDownloads.migrateLegacyAdaptiveDownloads(this@OmniPlayerApplication)
                NetworkDownloads.cleanupInterruptedPlaybackCaches(this@OmniPlayerApplication)
            } catch (error: Exception) {
                android.util.Log.e("OmniPlayer", "Storage bootstrap failed", error)
            } finally {
                storageBootstrap.complete(Unit)
            }
        }
    }

    private fun clearStaleWebViewProxy() {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) return
        val completed = java.util.concurrent.CountDownLatch(1)
        runCatching {
            androidx.webkit.ProxyController.getInstance().clearProxyOverride(
                java.util.concurrent.Executor { command ->
                    Thread(command, "omni-webview-proxy-reset").start()
                },
                Runnable { completed.countDown() }
            )
            if (!completed.await(3, java.util.concurrent.TimeUnit.SECONDS)) {
                android.util.Log.w("WebViewProxy", "Timed out clearing stale proxy override")
            }
        }.onFailure {
            android.util.Log.w("WebViewProxy", "Could not clear stale proxy override", it)
        }
    }

    override fun onActivityStopped(activity: Activity) {
        startedActivities--
        backgroundScope.launch {
            runCatching { UserDataBackup.snapshot(this@OmniPlayerApplication) }
                .onFailure { android.util.Log.e("OmniPlayer", "User data snapshot failed", it) }
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) {
        if (startedActivities++ == 0) TorrentTasks.refreshPublicTrackers(this)
    }
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

private fun com.omniplayer.network.NetworkDownloadTask.toMediaDownloadTask() = MediaDownloadTask(
    id = id,
    title = title,
    url = url,
    bytes = bytes,
    total = total,
    speed = speed,
    status = status,
    progress = progress,
    createdAt = createdAt,
    speedSampleAtElapsedMs = speedSampleAtElapsedMs
)

private fun hasMovieDownloadRecord(context: android.content.Context, task: com.omniplayer.network.NetworkDownloadTask): Boolean =
    com.omniplayer.movie.MovieLibrary.downloadRecords(context).any { record ->
        record.title == task.title && record.url == task.url
    }
