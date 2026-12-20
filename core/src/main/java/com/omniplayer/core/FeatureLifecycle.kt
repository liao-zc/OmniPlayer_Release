package com.omniplayer.core

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList

interface FeatureLifecycleParticipant {
    fun onAppForeground(context: Context) = Unit
}

object FeatureLifecycleRegistry {
    private val participants = CopyOnWriteArrayList<FeatureLifecycleParticipant>()
    fun register(participant: FeatureLifecycleParticipant) {
        if (participant !in participants) participants += participant
    }
    fun onAppForeground(context: Context) = participants.forEach { participant ->
        runCatching { participant.onAppForeground(context.applicationContext) }
    }
}
