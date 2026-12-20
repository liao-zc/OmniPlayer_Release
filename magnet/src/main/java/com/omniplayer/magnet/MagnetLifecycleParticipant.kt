package com.omniplayer.magnet

import android.content.Context
import com.omniplayer.core.FeatureLifecycleParticipant

object MagnetLifecycleParticipant : FeatureLifecycleParticipant {
    override fun onAppForeground(context: Context) {
        TorrentTasks.refreshPublicTrackers(context)
    }
}
