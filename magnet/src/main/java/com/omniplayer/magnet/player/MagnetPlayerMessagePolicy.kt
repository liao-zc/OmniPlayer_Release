package com.omniplayer.magnet.player

internal object MagnetPlayerMessagePolicy {
    fun shouldShowWaitingState(isLocalPlayback: Boolean): Boolean = !isLocalPlayback

    fun concise(message: String): String {
        val value = message.trim()
        return when {
            value.isBlank() -> ""
            value.contains("兼容解码") || value.contains("切换解码器") -> "正在切换解码器"
            value.contains("正在迁移已下载分片") || value.contains("检查本地音轨") -> "正在准备播放"
            value.contains("分片") && (value.contains("重试") || value.contains("等待")) -> "缓冲中，正在重试"
            value.startsWith("正在播放：") -> ""
            value.contains("失败") || value.contains("无法") -> "播放失败，可重试"
            else -> value.take(42)
        }
    }
}
