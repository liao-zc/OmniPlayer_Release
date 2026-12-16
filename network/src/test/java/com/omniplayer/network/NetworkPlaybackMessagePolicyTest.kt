package com.omniplayer.network

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkPlaybackMessagePolicyTest {
    @Test fun parserAndPlaybackMessagesUseCompactUserFacingText() {
        assertEquals("正在切换解析线路…", NetworkPlaybackMessagePolicy.concise("当前解析源「线路 2」未提取到媒体，正在尝试「线路 3」"))
        assertEquals("未找到可播放视频，请重试或换线路", NetworkPlaybackMessagePolicy.concise("未能从所选剧集解析出公开媒体地址，无法在内置播放器中播放。"))
        assertEquals("此视频受站点权限限制", NetworkPlaybackMessagePolicy.concise("该页面要求登录或会员授权"))
    }
}
