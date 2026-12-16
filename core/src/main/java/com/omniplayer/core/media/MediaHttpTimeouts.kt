package com.omniplayer.core.media

/** Shared HTTP timeouts for media requests on slower or lossy connections. */
object MediaHttpTimeouts {
    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 45_000
}
