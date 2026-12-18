package com.omniplayer.core.media

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlsLayoutPolicyTest {
    @Test fun embeddedControlBarUsesOneActionRow() {
        assertEquals(128.dp, PlayerControlsLayoutPolicy.embeddedHeight())
        assertEquals(48, PlayerControlsLayoutPolicy.CONTROL_ACTION_HEIGHT_DP)
        assertEquals(24, PlayerControlsLayoutPolicy.CONTROL_ICON_SIZE_DP)
    }

    @Test fun connectedPeerCountShowsOnlyDuringAnActiveDownload() {
        assertTrue(PlayerControlsLayoutPolicy.showConnectedPeers(download = true, paused = false, queued = false, complete = false, cancelled = false))
        assertFalse(PlayerControlsLayoutPolicy.showConnectedPeers(download = true, paused = true, queued = false, complete = false, cancelled = false))
        assertFalse(PlayerControlsLayoutPolicy.showConnectedPeers(download = true, paused = false, queued = false, complete = true, cancelled = false))
        assertFalse(PlayerControlsLayoutPolicy.showConnectedPeers(download = true, paused = false, queued = false, complete = false, cancelled = true))
    }

    @Test fun fullscreenControlVisibilityUsesSharedIdlePolicy() {
        assertEquals(2_000L, PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS)
        assertTrue(PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen = true, floating = false))
        assertFalse(PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen = false, floating = false))
        assertFalse(PlaybackControlsPolicy.shouldAutoHideFullscreen(fullscreen = true, floating = true))
    }
}