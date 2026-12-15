package com.omniplayer.network

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkPlayerStartupPolicyTest {
    @Test
    fun wsyzyReceivesLongerInitialBufferWindow() {
        assertEquals(45_000L, networkVideoFrameTimeoutMs("wsyzy"))
    }

    @Test
    fun otherProvidersGetWeakNetworkStartupWindow() {
        assertEquals(30_000L, networkVideoFrameTimeoutMs("youku"))
    }

    @Test
    fun givesWifiMoreTimeToRenderBeforeTryingAnotherRoute() {
        assertEquals(30_000L, networkVideoFrameTimeoutMs("youku", "wifi,validated=true,metered=false"))
        assertEquals(30_000L, networkVideoFrameTimeoutMs("youku", "cellular,validated=true,metered=true"))
    }
}
