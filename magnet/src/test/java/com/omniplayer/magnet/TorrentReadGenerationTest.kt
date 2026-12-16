package com.omniplayer.magnet

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentReadGenerationTest {
    @Test fun seekInvalidatesBlockedReadsButKeepsNewRangeRequestsCurrent() {
        val generations = TorrentReadGeneration()
        val blockedRead = generations.capture()

        val afterSeek = generations.advance()
        val seekRead = generations.capture()

        assertFalse(generations.isCurrent(blockedRead))
        assertTrue(generations.isCurrent(afterSeek))
        assertTrue(generations.isCurrent(seekRead))
    }
}
