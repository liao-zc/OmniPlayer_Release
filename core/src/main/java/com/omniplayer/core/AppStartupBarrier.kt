package com.omniplayer.core

/** Lets feature entry points wait for app-wide data migrations without depending on the app module. */
interface AppStartupBarrier {
    suspend fun awaitReady()
}
