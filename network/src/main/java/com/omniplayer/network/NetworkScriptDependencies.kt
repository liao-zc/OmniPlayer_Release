package com.omniplayer.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Fetch userscript dependencies together while preserving their declared execution order. */
internal suspend fun loadScriptDependencies(
    urls: List<String>,
    fetch: (String) -> String?
): List<String> = coroutineScope {
    val requestLimit = Semaphore(4)
    urls.map { url -> async(Dispatchers.IO) { requestLimit.withPermit { runCatching { fetch(url) }.getOrNull() } } }
        .awaitAll()
        .filterNotNull()
}
