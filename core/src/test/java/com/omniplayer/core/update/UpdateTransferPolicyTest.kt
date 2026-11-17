package com.omniplayer.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTransferPolicyTest {
    @Test
    fun progressPublicationIsThrottledToAtMostTwicePerSecond() {
        assertFalse(UpdateTransferPolicy.shouldPublishProgress(499L, 0L))
        assertTrue(UpdateTransferPolicy.shouldPublishProgress(500L, 0L))
        assertFalse(UpdateTransferPolicy.shouldPublishProgress(1_499L, 1_000L))
        assertTrue(UpdateTransferPolicy.shouldPublishProgress(1_500L, 1_000L))
    }
}
