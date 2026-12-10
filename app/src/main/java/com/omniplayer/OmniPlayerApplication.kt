package com.omniplayer

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.UserDataBackup
import com.omniplayer.core.AppUpdater
import com.omniplayer.core.media.PlaybackGateway
import com.omniplayer.core.media.PlaybackGatewayRegistry
import com.omniplayer.magnet.TorrentTasks
import com.omniplayer.network.NetworkScriptLoader
import com.omniplayer.network.NetworkPlayerActivity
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
        PlaybackGatewayRegistry.register(PlaybackGateway { context, request ->
            context.startActivity(Intent(context, NetworkPlayerActivity::class.java)
                .putExtra(NetworkPlayerActivity.EXTRA_URL, request.url)
                .putExtra(NetworkPlayerActivity.EXTRA_TITLE, request.title)
                .putExtra(NetworkPlayerActivity.EXTRA_SERIES_TITLE, request.seriesTitle)
                .putExtra(NetworkPlayerActivity.EXTRA_SITE, request.sourceName)
                .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, request.sourceId)
                .putExtra(NetworkPlayerActivity.EXTRA_POSTER, request.poster)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
            } catch (error: Exception) {
                android.util.Log.e("OmniPlayer", "Storage bootstrap failed", error)
            } finally {
                storageBootstrap.complete(Unit)
            }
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
