package com.omniplayer.network

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkPlayerStartupPolicyTest {
    @Test
    fun wsyzyReceivesLongerInitialBufferWindow() {
        assertEquals(30_000L, networkVideoFrameTimeoutMs("wsyzy"))
    }

    @Test
    fun otherProvidersAdvanceAfterShortNoFrameWindow() {
        assertEquals(8_000L, networkVideoFrameTimeoutMs("youku"))
    }
}
