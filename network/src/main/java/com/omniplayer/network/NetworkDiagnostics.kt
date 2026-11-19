package com.omniplayer.network

import java.util.logging.Level
import java.util.logging.Logger

/** Logger shared by provider code that also runs in the plain JVM acceptance suite. */
internal object NetworkDiagnostics {
    fun info(tag: String, message: String) {
        Logger.getLogger(tag).info(message)
    }

    fun warn(tag: String, message: String, error: Throwable? = null) {
        Logger.getLogger(tag).log(Level.WARNING, message, error)
    }
}
