package com.omniplayer.network

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkScriptDependenciesTest {
    @Test
    fun dependenciesLoadInParallelAndKeepDeclaredOrder() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val urls = listOf("first.js", "missing.js", "third.js")

        val loaded = loadScriptDependencies(urls) { url ->
            val now = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, now) }
            try {
                Thread.sleep(80)
                if (url == "missing.js") null else "body:$url"
            } finally {
                active.decrementAndGet()
            }
        }

        assertTrue("dependencies should overlap instead of serially waiting", peak.get() > 1)
        assertEquals(listOf("body:first.js", "body:third.js"), loaded)
    }
}
