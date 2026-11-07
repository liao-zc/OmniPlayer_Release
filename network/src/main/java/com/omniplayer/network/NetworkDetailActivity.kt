package com.omniplayer.network

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Site detail and episode-selection stage. Only public media URLs are handed to the native player/downloader. */
class NetworkDetailActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val video = NetworkVideo(
            id = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty(),
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
            url = intent.getStringExtra(EXTRA_PAGE_URL).orEmpty(),
            poster = intent.getStringExtra(EXTRA_POSTER).orEmpty(),
            description = intent.getStringExtra(EXTRA_DESCRIPTION).orEmpty(),
            episodes = NetworkEpisodeJson.decode(intent.getStringExtra(EXTRA_EPISODES))
        )
        val site = NetworkSites.load(this).firstOrNull { it.id == intent.getStringExtra(EXTRA_SITE_ID) }
            ?: NetworkSites.defaults.firstOrNull { it.id == intent.getStringExtra(EXTRA_SITE_ID) }
            ?: NetworkSites.defaults.first()
        if (video.url.isBlank()) { finish(); return }
        val autoDownload = intent.getBooleanExtra(EXTRA_AUTO_DOWNLOAD, false)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                var detail by remember { mutableStateOf<NetworkDetail?>(null) }
                var loading by remember { mutableStateOf(true) }
                var resolving by remember { mutableStateOf(false) }
                var message by remember { mutableStateOf("") }
                val scope = rememberCoroutineScope()
                LaunchedEffect(site.id, video.url) {
                    loading = true
                    val result = runCatching { withContext(Dispatchers.IO) { NetworkCatalog.fetchDetail(site, video) } }
                    detail = result.getOrNull()
                    message = when {
                        result.isFailure -> "\u65e0\u6cd5\u8bfb\u53d6\u8be5\u7ad9\u70b9\u7684\u516c\u5f00\u8be6\u60c5\u3002"
                        detail?.episodes.isNullOrEmpty() -> "\u8be5\u9875\u9762\u6ca1\u6709\u63d0\u53d6\u5230\u53ef\u9009\u7684\u6b63\u7247\u6216\u5267\u96c6\u3002"
                        else -> ""
                    }
                    loading = false
                    if (autoDownload && detail?.episodes?.isNotEmpty() == true) {
                        playEpisode(detail!!.episodes.first(), download = true, onBusy = { resolving = it }, onMessage = { message = it })
                    }
                }
                BackHandler { finish() }
                Column(Modifier.fillMaxSize().background(Color(0xFFF3F7F8)).safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth().height(56.dp).background(Color.White), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "\u8fd4\u56de", tint = Color(0xFF263238)) }
                        Text(detail?.video?.title ?: video.title, Modifier.weight(1f).padding(end = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFF263238))
                    }
                    Text(site.name, Modifier.padding(start = 16.dp, top = 8.dp), style = MaterialTheme.typography.labelMedium, color = Color(0xFF607078))
                    detail?.description?.takeIf(String::isNotBlank)?.let {
                        Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("\u9009\u62e9\u5267\u96c6", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        if (resolving) CircularProgressIndicator(modifier = Modifier.height(22.dp), strokeWidth = 2.dp)
                    }
                    when {
                        loading -> androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        detail?.episodes.isNullOrEmpty() -> androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { Text(message) }
                        else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            detail!!.groups.forEach { group ->
                                item(key = "group-${group.title}") { Text(group.title, Modifier.padding(start = 4.dp, top = 8.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
                                items(group.episodes, key = { it.id }) { episode ->
                                    Surface(color = Color.White, shape = MaterialTheme.shapes.medium) {
                                        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(episode.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            IconButton(enabled = !resolving, onClick = { scope.launch { playEpisode(episode, false, { resolving = it }, { message = it }) } }) {
                                                Icon(Icons.Default.PlayArrow, "\u64ad\u653e${episode.title}")
                                            }
                                            IconButton(enabled = !resolving, onClick = { scope.launch { playEpisode(episode, true, { resolving = it }, { message = it }) } }) {
                                                Icon(Icons.Default.Download, "\u4e0b\u8f7d${episode.title}")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (message.isNotBlank() && detail?.episodes?.isNotEmpty() == true) {
                        Text(message, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }

    private suspend fun playEpisode(episode: NetworkEpisode, download: Boolean, onBusy: (Boolean) -> Unit, onMessage: (String) -> Unit) {
        onBusy(true)
        onMessage("")
        try {
            val mediaUrl = withContext(Dispatchers.IO) { NetworkCatalog.resolveEpisodeMedia(siteForIntent(), episode) }
            if (mediaUrl.isBlank()) {
                onMessage("\u6ca1\u6709\u53d6\u5f97\u7ad9\u70b9\u63d0\u4f9b\u7684\u516c\u5f00\u64ad\u653e\u5730\u5740\uff1b\u8bf7\u4f7f\u7528\u7ad9\u70b9\u5b98\u65b9\u6388\u6743\u7684\u64ad\u653e\u65b9\u5f0f\u3002")
                return
            }
            val parentTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
            val title = if (episode.title == parentTitle) parentTitle else "$parentTitle - ${episode.title}"
            val playable = NetworkVideo(episode.id, title, episode.pageUrl, intent.getStringExtra(EXTRA_POSTER).orEmpty(), mediaUrl = mediaUrl)
            if (download) {
                val mediaExtension = mediaUrl.substringBefore('?').substringAfterLast('.', "").lowercase()
                if (mediaExtension == "m3u8" || mediaExtension == "mpd") {
                    onMessage("\u8be5\u7ad9\u70b9\u63d0\u4f9b\u7684\u662f HLS/DASH \u6d41\uff0c\u53ef\u76f4\u63a5\u5728\u5e94\u7528\u5185\u64ad\u653e\uff0c\u76ee\u524d\u4e0d\u4f5c\u4e3a\u5355\u6587\u4ef6\u4e0b\u8f7d\u3002")
                    return
                }
                NetworkDownloads.enqueue(this, playable, siteForIntent().name)
                onMessage("\u5df2\u52a0\u5165\u4e0b\u8f7d\u4efb\u52a1")
            } else {
                val record = NetworkRecord(episode.id, title, mediaUrl, siteForIntent().name, playable.poster)
                NetworkLibrary.addToPlaylist(this, record)
                NetworkLibrary.recordHistory(this, record)
                startActivity(Intent(this, NetworkPlayerActivity::class.java)
                    .putExtra(NetworkPlayerActivity.EXTRA_URL, mediaUrl)
                    .putExtra(NetworkPlayerActivity.EXTRA_TITLE, title)
                    .putExtra(NetworkPlayerActivity.EXTRA_SITE, siteForIntent().name)
                    .putExtra(NetworkPlayerActivity.EXTRA_REFERER, episode.pageUrl)
                    .putExtra(NetworkPlayerActivity.EXTRA_POSTER, playable.poster))
            }
        } catch (error: Exception) {
            onMessage(error.localizedMessage ?: "\u89e3\u6790\u64ad\u653e\u5730\u5740\u5931\u8d25")
        } finally {
            onBusy(false)
        }
    }

    private fun siteForIntent(): NetworkSite {
        val id = intent.getStringExtra(EXTRA_SITE_ID).orEmpty()
        return NetworkSites.load(this).firstOrNull { it.id == id }
            ?: NetworkSites.defaults.firstOrNull { it.id == id }
            ?: NetworkSites.defaults.first()
    }

    companion object {
        const val EXTRA_VIDEO_ID = "network-detail-video-id"
        const val EXTRA_TITLE = "network-detail-title"
        const val EXTRA_PAGE_URL = "network-detail-page-url"
        const val EXTRA_DESCRIPTION = "network-detail-description"
        const val EXTRA_POSTER = "network-detail-poster"
        const val EXTRA_EPISODES = "network-detail-episodes"
        const val EXTRA_SITE_ID = "network-detail-site-id"
        const val EXTRA_AUTO_DOWNLOAD = "network-detail-auto-download"
    }
}
