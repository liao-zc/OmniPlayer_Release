package com.omniplayer.core
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat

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
        // Android 10+ may block an Activity launch from a background package
        // replacement broadcast without reliably reporting that to the caller.
        // Post a fallback first; MainActivity clears it if automatic launch works.
        UpdateInstallNotice.show(context)
        runCatching { context.startActivity(launch) }
            .onFailure { android.util.Log.e("OmniPlayerUpdater", "Installed app could not be relaunched automatically", it) }
    }
}

object UpdateInstallNotice {
    private const val CHANNEL = "update-installed"
    private const val ID = 43

    fun show(context: Context) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "软件更新完成", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                ?: return
            val pending = PendingIntent.getActivity(
                context, ID, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.notify(ID, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("OmniPlayer 已更新")
                .setContentText("点按此通知打开更新后的应用")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build())
        }.onFailure { android.util.Log.e("OmniPlayerUpdater", "Could not show update launch notification", it) }
    }

    fun clear(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(ID) }
    }
}
