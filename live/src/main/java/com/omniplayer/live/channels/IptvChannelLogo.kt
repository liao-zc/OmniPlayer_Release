package com.omniplayer.live.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniplayer.core.ui.CachedRemoteImage
import android.util.Log

@Composable
internal fun IptvChannelLogo(name: String, logoUrl: String, modifier: Modifier) {
    val logoCandidates = remember(logoUrl) { IptvLogoCandidates.forUrl(logoUrl) }
    val logoCandidateIndex = remember(logoUrl) { mutableIntStateOf(0) }
    val logoFailed = remember(logoUrl) { androidx.compose.runtime.mutableStateOf(false) }
    val lightArtwork = remember(logoUrl) {
        runCatching { java.net.URI(logoUrl).host.equals("live.fanmingming.cn", true) }.getOrDefault(false)
    }
    val mark = Regex("^CCTV[-_ ]?\\d{1,2}", RegexOption.IGNORE_CASE)
        .find(name.trim())?.value?.replace(Regex("[-_ ]"), "")?.uppercase()
        ?: name.trim().substringBefore(' ').take(4).ifBlank { "TV" }
    val fontSize = if (mark.length > 3) 10.sp else 14.sp

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (lightArtwork && !logoFailed.value) Color(0xFF78909C)
                else MaterialTheme.colorScheme.surfaceVariant
            ),
        contentAlignment = Alignment.Center
    ) {
        if (logoUrl.isBlank() || logoFailed.value) {
            Text(
                text = mark,
                color = MaterialTheme.colorScheme.primary,
                fontSize = fontSize,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
        if (logoCandidateIndex.intValue < logoCandidates.size) {
            CachedRemoteImage(
                logoCandidates[logoCandidateIndex.intValue],
                "$name 频道图标",
                Modifier.fillMaxSize(),
                ContentScale.Fit,
                feature = "live",
                onError = { error ->
                    if (logoCandidateIndex.intValue + 1 < logoCandidates.size) {
                        logoCandidateIndex.intValue++
                    } else {
                        logoFailed.value = true
                        Log.w("IptvChannelLogo", "图标加载失败 name=$name error=${error.javaClass.simpleName}")
                    }
                }
            )
        }
    }
}

internal object IptvLogoCandidates {
    fun forUrl(value: String): List<String> {
        val original = value.trim()
        if (original.isBlank()) return emptyList()
        val uri = runCatching { java.net.URI(original.replace(" ", "%20")) }.getOrNull()
            ?: return listOf(original)
        if (!uri.host.equals("live.fanmingming.cn", ignoreCase = true)) return listOf(original)
        val path = uri.rawPath.orEmpty()
        if (!path.startsWith("/tv/")) return listOf(original)
        val mirror = "https://cdn.jsdelivr.net/gh/fanmingming/live@main$path" +
            uri.rawQuery?.let { "?$it" }.orEmpty()
        return listOf(mirror, original).distinct()
    }
}
