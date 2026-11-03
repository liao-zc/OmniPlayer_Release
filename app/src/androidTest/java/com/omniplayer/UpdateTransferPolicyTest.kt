package com.omniplayer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omniplayer.core.UpdateTransferPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateTransferPolicyTest {
    @Test fun validPartialResponseContinuesAtExactRequestedByte() {
        val plan = UpdateTransferPolicy.plan(206, 1024, "bytes 1024-2047/4096", 1024)
        assertEquals(1024L, plan.writeOffset)
        assertEquals(4096L, plan.totalBytes)
        assertFalse(plan.restartFromZero)
    }

    @Test fun serverIgnoringRangeRestartsFromCompleteResponse() {
        val plan = UpdateTransferPolicy.plan(200, 1024, null, 4096)
        assertEquals(0L, plan.writeOffset)
        assertEquals(4096L, plan.totalBytes)
        assertFalse(plan.restartFromZero)
    }

    @Test fun mismatchedOrMalformedPartialRangeIsDiscardedAndRetried() {
        assertTrue(UpdateTransferPolicy.plan(206, 1024, "bytes 0-1023/4096", 1024).restartFromZero)
        assertTrue(UpdateTransferPolicy.plan(206, 1024, null, 1024).restartFromZero)
    }

    @Test fun transientWifiAndServerFailuresAreRetryableButPermanentErrorsAreNot() {
        listOf(408, 425, 429, 500, 502, 503, 599).forEach { assertTrue("HTTP $it", UpdateTransferPolicy.isRetryableStatus(it)) }
        listOf(200, 206, 301, 403, 404).forEach { assertFalse("HTTP $it", UpdateTransferPolicy.isRetryableStatus(it)) }
    }

    @Test fun onlySha256DigestsAreAcceptedForPackageIntegrityCheck() {
        assertTrue(UpdateTransferPolicy.isSha256("a".repeat(64)))
        assertFalse(UpdateTransferPolicy.isSha256("not-a-digest"))
    }
}
