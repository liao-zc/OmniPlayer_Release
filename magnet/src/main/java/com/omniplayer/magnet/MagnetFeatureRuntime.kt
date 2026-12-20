package com.omniplayer.magnet

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Initializes Magnet storage and native state only when Magnet is opened. */
object MagnetFeatureRuntime {
    private val initializationLock = Mutex()
    private var initializedFor: Context? = null

    suspend fun ensureInitialized(context: Context) {
        val appContext = context.applicationContext
        initializationLock.withLock {
            if (initializedFor === appContext) return
            withContext(Dispatchers.IO) {
                TorrentTasks.initialize(appContext)
                TorrentTasks.migrateStorageRoots(appContext)
                TorrentNativeLibrary.preload()
            }
            initializedFor = appContext
        }
    }
}
