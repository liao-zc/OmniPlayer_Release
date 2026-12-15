package com.omniplayer.live.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omniplayer.core.ui.CachedRemoteImage

@Composable
internal fun IptvChannelLogo(name: String, logoUrl: String, modifier: Modifier) {
    val mark = Regex("^CCTV[-_ ]?\\d{1,2}", RegexOption.IGNORE_CASE)
        .find(name.trim())?.value?.replace(Regex("[-_ ]"), "")?.uppercase()
        ?: name.trim().substringBefore(' ').take(4).ifBlank { "TV" }
    val fontSize = if (mark.length > 3) 10.sp else 14.sp

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = mark,
            color = MaterialTheme.colorScheme.primary,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        if (logoUrl.isNotBlank()) {
            CachedRemoteImage(logoUrl, "$name 频道图标", Modifier.fillMaxSize(), ContentScale.Fit)
        }
    }
}
