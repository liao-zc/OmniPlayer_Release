package com.omniplayer.magnet

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentMetadataPolicyTest {
    @Test fun metadataCallbackOnlyRestoresTheCurrentActiveHandle() {
        assertTrue(TorrentMetadataPolicy.shouldAttachMetadata(true, false, true))
        assertFalse(TorrentMetadataPolicy.shouldAttachMetadata(false, false, true))
        assertFalse(TorrentMetadataPolicy.shouldAttachMetadata(true, true, true))
        assertFalse(TorrentMetadataPolicy.shouldAttachMetadata(true, false, false))
    }

    @Test fun liveReadWaitsUntilBothHandleAndMetainfoAreReady() {
        assertTrue(TorrentMetadataPolicy.isReadable(true, true))
        assertFalse(TorrentMetadataPolicy.isReadable(false, true))
        assertFalse(TorrentMetadataPolicy.isReadable(true, false))
        assertFalse(TorrentMetadataPolicy.isReadable(false, false))
    }
}
