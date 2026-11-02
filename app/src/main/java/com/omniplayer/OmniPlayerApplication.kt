package com.omniplayer

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.omniplayer.core.SettingsStore
import com.omniplayer.core.UserDataBackup
import com.omniplayer.core.AppUpdater

class OmniPlayerApplication : Application(), Application.ActivityLifecycleCallbacks {
    override fun onCreate() {
        super.onCreate()
        // Restore before Activities or torrent services read preferences.
        UserDataBackup.restoreIfNeeded(this)
        AppUpdater.reconcileMissingUpdateArtifact(this)
        // Move older app-private BT folders while the old package data is still present.
        SettingsStore.root(this, download = true)
        SettingsStore.root(this, download = false)
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStopped(activity: Activity) {
        UserDataBackup.snapshot(this)
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
