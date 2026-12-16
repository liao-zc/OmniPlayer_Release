package com.omniplayer.magnet

import com.omniplayer.magnet.protocol.ed2k.Ed2kTransferEngine
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Ed2kTransferEngineTest {
    @Test fun nativeBackendAcceptsAndRemovesAValidFileLink() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val hash = "0123456789abcdef0123456789abcdef"
        val source = "ed2k://|file|sample.bin|1024|$hash|/"
        val output = File(context.cacheDir, "ed2k-test-${System.nanoTime()}").apply { mkdirs() }

        Ed2kTransferEngine.initialize(context)
        try {
            assertEquals(hash, Ed2kTransferEngine.add(source, output))
            assertFalse(Ed2kTransferEngine.isComplete(hash))
            assertFalse(Ed2kTransferEngine.isRangeReady(hash, 0, 0))
        } finally {
            Ed2kTransferEngine.remove(hash, true)
            output.deleteRecursively()
        }
    }

    @Test fun nativeBackendStartsKadAndServerSearchAndReturnsAConsumableSnapshot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Ed2kTransferEngine.initialize(context)

        Ed2kTransferEngine.startSearch("OmniPlayer eD2k bridge check")
        val snapshot = JSONObject(Ed2kTransferEngine.searchResults())
        assertFalse(snapshot.optString("state").isBlank())
        assertNotNull(snapshot.optJSONArray("results"))
        Ed2kTransferEngine.stopSearch()
    }
}
