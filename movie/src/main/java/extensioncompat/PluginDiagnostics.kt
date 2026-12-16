package com.github.catvod.crawler

/** Logging bridge exposed through the Java extension API. */
class SpiderDebug private constructor() {
    companion object {
        @Volatile private var enabled = false

        @JvmStatic fun isDebug(): Boolean = enabled
        @JvmStatic fun setDebug(value: Boolean) { enabled = value }
        @JvmStatic fun log(message: String) {
            if (enabled) android.util.Log.d("MovieExtension", message)
        }
        @JvmStatic fun log(message: Any?) = log(message.toString())
        @JvmStatic fun log(error: Throwable) {
            if (enabled) android.util.Log.d("MovieExtension", "Extension diagnostic", error)
        }
        @JvmStatic fun log(message: String, error: Throwable) {
            if (enabled) android.util.Log.d("MovieExtension", message, error)
        }
        @JvmStatic fun error(message: String) = log(message)
        @JvmStatic fun error(error: Throwable) = log(error)
        @JvmStatic fun print(message: String) = log(message)
    }
}
