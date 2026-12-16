package com.omniplayer.core

import android.content.Context
import java.io.File

interface FeatureCacheHandler {
    val featureId: String
    val title: String
    fun sizeBytes(context: Context): Long
    suspend fun clear(context: Context)
}

object FeatureCacheRegistry {
    private val handlers = linkedMapOf<String, FeatureCacheHandler>()

    @Synchronized
    fun register(handler: FeatureCacheHandler) {
        handlers[handler.featureId] = handler
    }

    @Synchronized
    fun all(): List<FeatureCacheHandler> = handlers.values.toList()

    @Synchronized
    fun get(featureId: String): FeatureCacheHandler? = handlers[featureId]

    suspend fun clear(context: Context, featureId: String) {
        requireNotNull(get(featureId)) { "Cache handler is not registered: $featureId" }.clear(context)
    }
}

fun File.directorySizeBytes(): Long {
    if (isFile) return length()
    return walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
