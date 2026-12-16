package com.omniplayer.magnet

import com.omniplayer.magnet.model.TorrentReadAvailabilityPolicy
import com.omniplayer.magnet.model.TorrentReadState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class TorrentReadAvailabilityPolicyTest {
    @Test fun rediscoversPeersOnlyAfterKnownPieceSupplyStaysEmpty() {
        val waiting = TorrentReadState(
            fileOffset = 70_000,
            piece = 8,
            block = 2,
            safeReadable = false,
            peersWithPiece = 0,
            updatedAtMs = 10_000,
            noSourceSinceMs = 10_000
        )

        assertFalse(TorrentReadAvailabilityPolicy.shouldRediscover(waiting.copy(updatedAtMs = 14_999), 14_999))
        assertTrue(TorrentReadAvailabilityPolicy.shouldRediscover(waiting.copy(updatedAtMs = 15_000), 15_000))
        assertFalse(TorrentReadAvailabilityPolicy.shouldRediscover(null, 20_000))
        assertFalse(TorrentReadAvailabilityPolicy.shouldRediscover(waiting, 17_501))
        assertFalse(TorrentReadAvailabilityPolicy.shouldRediscover(waiting.copy(peersWithPiece = -1), 20_000))
        assertFalse(TorrentReadAvailabilityPolicy.shouldRediscover(waiting.copy(peersWithPiece = 1), 20_000))
        assertFalse(TorrentReadAvailabilityPolicy.shouldRediscover(waiting.copy(safeReadable = true), 20_000))
    }

    @Test fun rediscoveryRetriesBackOffPerBlockedRead() {
        assertEquals(0L, TorrentReadAvailabilityPolicy.rediscoveryDelayMs(0))
        assertEquals(15_000L, TorrentReadAvailabilityPolicy.rediscoveryDelayMs(1))
        assertEquals(30_000L, TorrentReadAvailabilityPolicy.rediscoveryDelayMs(2))
        assertEquals(60_000L, TorrentReadAvailabilityPolicy.rediscoveryDelayMs(10))
        assertTrue(TorrentReadAvailabilityPolicy.shouldRetryRediscovery(0, 0L, 100L))
        assertFalse(TorrentReadAvailabilityPolicy.shouldRetryRediscovery(1, 10_000L, 20_000L))
        assertTrue(TorrentReadAvailabilityPolicy.shouldRetryRediscovery(1, 10_000L, 25_000L))
    }
}
