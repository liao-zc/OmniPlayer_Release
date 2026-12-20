package com.omniplayer.network

internal object NetworkPlaybackMessagePolicy {
    fun concise(message: String): String {
        val value = message.trim()
        return when {
            value.isBlank() -> ""
            value.contains("重新连接") -> value
            value.contains("声音") && value.contains("画面") -> "线路无画面，正在切换…"
            value.contains("正在使用官方剧集页重新请求") -> "线路受限，正在重试…"
            value.contains("下一解析") || value.contains("切换解析") || value.contains("尝试下一") || value.contains("正在尝试") ||
                (value.contains("尝试") && value.contains("线路")) -> "正在切换解析线路…"
            value.contains("未发现") || value.contains("未提取") || value.contains("没有提取到") || value.contains("未能从") ->
                "未找到可播放视频，请重试或换线路"
            value.contains("登录") || value.contains("会员") || value.contains("DRM") || value.contains("授权") -> "此视频受站点权限限制"
            value.contains("失败") || value.contains("暂不可用") || value.contains("拒绝") -> "播放暂不可用，可重试"
            value.contains("解析") || value.contains("提取") || value.contains("正在") -> "正在解析视频…"
            else -> value.take(48)
        }
    }
}

internal object NetworkPlaybackFallbackPolicy {
    fun allowsParserFallback(siteId: String): Boolean = siteId != "movie-cms"
}
