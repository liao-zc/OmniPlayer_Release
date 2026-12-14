package com.omniplayer.core.ui

import android.os.Build
import android.app.Activity
import androidx.core.view.WindowCompat

/** Keep system icons legible over the light app surfaces used with Android 15 edge-to-edge. */
fun Activity.useDarkSystemBarIconsOnEdgeToEdge() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = true
        isAppearanceLightNavigationBars = true
    }
}
