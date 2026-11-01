package com.omniplayer.core
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context

class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = SettingsStore.prefs(context)
        val installedVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }.getOrDefault("")
        val apkVersion = prefs.getString("update-version", null).orEmpty()
        // Keep the downloaded APK when this replacement was unrelated to the pending app update.
        if (apkVersion.isNotBlank() && installedVersion.removePrefix("v") == apkVersion.removePrefix("v") && prefs.getString("update-state", "") == "ready") {
            prefs.getString("update-apk-path", null)?.let { path -> runCatching { java.io.File(path).delete() } }
            prefs.edit().remove("pending-update-apk").remove("update-apk-path").remove("update-url")
                .remove("update-version").remove("update-notes").putString("update-state", "installed").apply()
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        runCatching { context.startActivity(launch) }
            .onFailure { android.util.Log.e("OmniPlayerUpdater", "Installed app could not be relaunched automatically", it) }
    }
}
