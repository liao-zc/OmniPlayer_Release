package com.omniplayer

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.omniplayer.core.AppUpdater
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.UserDataBackup
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.FeatureCacheRegistry
import com.omniplayer.core.FeatureLifecycleRegistry
import com.omniplayer.magnet.MagnetLifecycleParticipant
import com.omniplayer.media.MediaDownloads
import com.omniplayer.network.NetworkMediaDownloadGateway
import com.omniplayer.movie.MovieMediaDownloadGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

class OmniPlayerApplication : Application(), Application.ActivityLifecycleCallbacks {
    private val dispatcher = Executors.newSingleThreadExecutor { task ->
        Thread(task, "omni-storage-maintenance").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val backgroundScope = CoroutineScope(SupervisorJob() + dispatcher)
    private val storageBootstrap = CompletableDeferred<Unit>()
    private var startedActivities = 0

    suspend fun awaitStorageBootstrap() = storageBootstrap.await()

    override fun onCreate() {
        super.onCreate()
        FeatureCacheRegistry.register(com.omniplayer.magnet.MagnetFeatureCacheHandler)
        FeatureCacheRegistry.register(com.omniplayer.live.LiveFeatureCacheHandler)
        FeatureCacheRegistry.register(com.omniplayer.movie.MovieFeatureCacheHandler)
        FeatureCacheRegistry.register(com.omniplayer.network.NetworkFeatureCacheHandler)
        FeatureLifecycleRegistry.register(MagnetLifecycleParticipant)
        MovieMediaDownloadGateway.install()
        NetworkMediaDownloadGateway.install()
        runCatching { UserDataBackup.restorePreferencesIfNeeded(this) }
            .onFailure { android.util.Log.e("OmniPlayer", "Preference restore failed", it) }
        registerActivityLifecycleCallbacks(this)
        backgroundScope.launch {
            try {
                UserDataBackup.restoreIfNeeded(this@OmniPlayerApplication)
                AppUpdater.migrateLegacyUpdateDirectory(this@OmniPlayerApplication)
                AppUpdater.reconcileMissingUpdateArtifact(this@OmniPlayerApplication)
                SettingsStore.root(this@OmniPlayerApplication, download = true)
                SettingsStore.root(this@OmniPlayerApplication, download = false)
                MediaDownloads.migrateLegacyAdaptiveDownloads(this@OmniPlayerApplication)
                MediaDownloads.cleanupInterruptedPlaybackCaches(this@OmniPlayerApplication)
            } catch (error: Exception) {
                android.util.Log.e("OmniPlayer", "Storage bootstrap failed", error)
            } finally {
                storageBootstrap.complete(Unit)
            }
        }
    }

    override fun onActivityStopped(activity: Activity) {
        if (--startedActivities != 0) return
        backgroundScope.launch {
            runCatching { UserDataBackup.snapshot(this@OmniPlayerApplication) }
                .onFailure { android.util.Log.e("OmniPlayer", "User data snapshot failed", it) }
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) {
        if (startedActivities++ == 0) FeatureLifecycleRegistry.onAppForeground(this)
    }
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
