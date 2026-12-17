package com.omniplayer.magnet

import com.omniplayer.magnet.player.MagnetPlayerMessagePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MagnetPlayerMessagePolicyTest {
    @Test fun localPlaybackHidesWaitingAndDownloadStatePrompts() {
        assertFalse(MagnetPlayerMessagePolicy.shouldShowWaitingState(isLocalPlayback = true))
        assertTrue(MagnetPlayerMessagePolicy.shouldShowWaitingState(isLocalPlayback = false))
    }

    @Test fun waitAndFailurePromptsStayShort() {
        assertEquals("缓冲中，正在重试", MagnetPlayerMessagePolicy.concise("分片 12 / 块 4 等待超时，已重新请求，正在自动重试"))
        assertEquals("播放失败，可重试", MagnetPlayerMessagePolicy.concise("播放器准备失败：详细解码异常及文件偏移"))
        assertEquals("", MagnetPlayerMessagePolicy.concise("正在播放：/storage/emulated/0/very/long/path/video.mkv"))
    }
}
