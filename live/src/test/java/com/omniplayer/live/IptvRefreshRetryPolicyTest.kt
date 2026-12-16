package com.omniplayer.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class IptvRefreshRetryPolicyTest {
    @Test
    fun retriesTransientNetworkAndServerFailures() {
        assertTrue(IptvRefreshRetryPolicy.isRetryable(SocketTimeoutException("slow")))
        assertTrue(IptvRefreshRetryPolicy.isRetryable(IllegalStateException("HTTP 503")))
        assertTrue(IptvRefreshRetryPolicy.isRetryable(IllegalStateException("HTTP 429")))
    }

    @Test
    fun doesNotRetryPermanentClientFailuresOrParseErrors() {
        assertFalse(IptvRefreshRetryPolicy.isRetryable(IllegalStateException("HTTP 404")))
        assertFalse(IptvRefreshRetryPolicy.isRetryable(IllegalArgumentException("invalid playlist")))
    }
}
