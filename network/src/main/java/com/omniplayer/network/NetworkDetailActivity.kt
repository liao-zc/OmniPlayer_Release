package com.omniplayer.network

import com.omniplayer.core.AppTheme
import com.omniplayer.core.ui.useDarkSystemBarIconsOnEdgeToEdge

import com.omniplayer.network.model.*

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Site detail and episode-selection stage. Only public media URLs are handed to the native player/downloader. */
class NetworkDetailActivity : ComponentActivity() {
    private var resolveToken = 0
    private val cloudChoices = mutableStateOf<List<CloudChoice>>(emptyList())
    private var choiceResult: CompletableDeferred<CloudChoice?>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useDarkSystemBarIconsOnEdgeToEdge()
        NetworkScriptLoader.preload(applicationContext)
        val video = NetworkVideo(
            id = intent.getStringExtra(EXTRA_VIDEO_ID).orEmpty(),
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
            url = intent.getStringExtra(EXTRA_PAGE_URL).orEmpty(),
            poster = intent.getStringExtra(EXTRA_POSTER).orEmpty(),
            description = intent.getStringExtra(EXTRA_DESCRIPTION).orEmpty(),
            episodeCount = intent.getIntExtra(EXTRA_EPISODE_COUNT, 0),
            episodes = NetworkEpisodeJson.decode(intent.getStringExtra(EXTRA_EPISODES)),
            episodeCollectionId = intent.getStringExtra(EXTRA_EPISODE_COLLECTION_ID).orEmpty(),
            vipRequired = intent.getBooleanExtra(EXTRA_VIP_REQUIRED, false),
            isSupplementary = intent.getBooleanExtra(EXTRA_IS_SUPPLEMENTARY, false),
            siteId = intent.getStringExtra(EXTRA_SITE_ID).orEmpty(),
            searchSiteId = intent.getStringExtra(EXTRA_SEARCH_SITE_ID).orEmpty()
        )
        val site = NetworkSites.load(this).firstOrNull { it.id == intent.getStringExtra(EXTRA_SITE_ID) }
            ?: NetworkSites.defaults.firstOrNull { it.id == intent.getStringExtra(EXTRA_SITE_ID) }
            ?: NetworkSites.defaults.first()
        if (video.url.isBlank()) { finish(); return }
        val autoDownload = intent.getBooleanExtra(EXTRA_AUTO_DOWNLOAD, false)
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                var detail by remember { mutableStateOf<NetworkDetail?>(null) }
                var loading by remember { mutableStateOf(true) }
                var resolving by remember { mutableStateOf(false) }
                var message by remember { mutableStateOf("") }
                var detailReload by remember { mutableStateOf(0) }
                var autoDownloadStarted by remember { mutableStateOf(false) }
                var isFavorite by remember(video.url) { mutableStateOf(NetworkLibrary.favorites(this@NetworkDetailActivity).any { it.url == video.url }) }
                val scope = rememberCoroutineScope()
                val choices by cloudChoices
                val displaySeriesTitle = NetworkEpisodeDisplay.normalizeSeriesTitle(
                    video.title.ifBlank { detail?.video?.title.orEmpty() },
                    detail?.episodes.orEmpty(),
                    preferSelectedSeries = site.id == "wsyzy"
                )
                LaunchedEffect(site.id, video.url, detailReload) {
                    loading = true
                    val result = runCatching { withContext(Dispatchers.IO) { NetworkCatalog.fetchDetail(site, video) } }
                    detail = result.getOrNull()
                    message = when {
                        result.isFailure -> "\u65e0\u6cd5\u8bfb\u53d6\u8be5\u7ad9\u70b9\u7684\u516c\u5f00\u8be6\u60c5\u3002"
                        detail?.accessRestriction?.isNotBlank() == true -> detail!!.accessRestriction
                        detail?.episodes.isNullOrEmpty() -> "\u8be5\u9875\u9762\u6ca1\u6709\u63d0\u53d6\u5230\u53ef\u9009\u7684\u6b63\u7247\u6216\u5267\u96c6\u3002"
                        else -> ""
                    }
                    loading = false
                    if (autoDownload && !autoDownloadStarted && detail?.episodes?.isNotEmpty() == true) {
                        autoDownloadStarted = true
                        playEpisode(
                            detail!!.episodes.first(), detail!!.episodes, displaySeriesTitle,
                            download = true, onBusy = { resolving = it }, onMessage = { message = it }
                        )
                    }
                }
                BackHandler { finish() }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth().height(56.dp).background(MaterialTheme.colorScheme.surface), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "\u8fd4\u56de", tint = Color(0xFF263238)) }
                        Text(displaySeriesTitle, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFF263238))
                        IconButton(onClick = {
                            val favorite = NetworkRecord(video.id, video.title, video.url, site.name, video.poster)
                            if (isFavorite) NetworkLibrary.remove(this@NetworkDetailActivity, NetworkLibrary.FAVORITES_KEY, video.id)
                            else NetworkLibrary.addFavorite(this@NetworkDetailActivity, favorite)
                            isFavorite = !isFavorite
                        }) { Icon(if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (isFavorite) "取消收藏" else "收藏", tint = if (isFavorite) Color(0xFFE53935) else Color(0xFF087F79)) }
                    }
                    Text(site.name, Modifier.padding(start = 16.dp, top = 8.dp), style = MaterialTheme.typography.labelMedium, color = Color(0xFF607078))
                    detail?.description?.takeIf(String::isNotBlank)?.let {
                        Text(it, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("\u9009\u62e9\u5267\u96c6", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        detail?.let {
                            val availableEpisodes = it.groups.firstOrNull()?.episodes?.size ?: it.episodes.size
                            val countLabel = if (it.video.episodeCount > 0) {
                                "$availableEpisodes/${it.video.episodeCount}"
                            } else if (it.video.episodeCollectionId.isNotBlank()) {
                                "${availableEpisodes}集 · 总集数未知"
                            } else {
                                "${availableEpisodes}集"
                            }
                            Text(countLabel, style = MaterialTheme.typography.labelMedium, color = Color(0xFF607078))
                        }
                        if (resolving) CircularProgressIndicator(modifier = Modifier.height(22.dp), strokeWidth = 2.dp)
                    }
                    if (!loading && detail != null && detail!!.video.episodeCollectionId.isNotBlank() &&
                        (detail!!.video.episodeCount <= 0 || detail!!.groups.none { group -> group.episodes.size == detail!!.video.episodeCount })) {
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val completenessMessage = if (detail!!.video.episodeCount > 0) {
                                "剧集数与站点标注不一致，完整性未确认"
                            } else {
                                "站点未提供总集数，完整性未确认"
                            }
                            Text(completenessMessage, Modifier.weight(1f), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { detailReload++ }) { Text("\u91cd\u8bd5") }
                        }
                    }
                    when {
                        loading -> androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        detail?.episodes.isNullOrEmpty() -> androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(message)
                                TextButton(onClick = { detailReload++ }, enabled = !resolving) { Text("重新加载剧集") }
                            }
                        }
                        else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            detail!!.groups.forEachIndexed { groupIndex, group ->
                                item(key = "group-$groupIndex-${group.title}") { Text(group.title, Modifier.padding(start = 4.dp, top = 8.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
                                itemsIndexed(group.episodes, key = { episodeIndex, episode -> "episode-$groupIndex-$episodeIndex-${episode.id}" }) { _, episode ->
                                    val displayTitle = NetworkEpisodeDisplay.title(displaySeriesTitle, episode, preferSelectedSeries = site.id == "wsyzy")
                                    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
                                        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(displayTitle, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            IconButton(enabled = !resolving, onClick = { scope.launch {
                                                playEpisode(
                                                    episode = episode,
                                                    allEpisodes = group.episodes,
                                                    seriesTitle = displaySeriesTitle,
                                                    download = false,
                                                    onBusy = { resolving = it },
                                                    onMessage = { message = it }
                                                )
                                            } }) {
                                                Icon(Icons.Default.PlayArrow, "\u64ad\u653e$displayTitle")
                                            }
                                            IconButton(enabled = !resolving, onClick = { scope.launch {
                                                playEpisode(
                                                    episode = episode,
                                                    allEpisodes = group.episodes,
                                                    seriesTitle = displaySeriesTitle,
                                                    download = true,
                                                    onBusy = { resolving = it },
                                                    onMessage = { message = it }
                                                )
                                            } }) {
                                                Icon(Icons.Default.Download, "\u4e0b\u8f7d$displayTitle")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (message.isNotBlank() && detail?.episodes?.isNotEmpty() == true) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (choices.isNotEmpty()) {
                    AlertDialog(
                        onDismissRequest = { resolveChoice(null) },
                        title = { Text("\u9009\u62e9\u64ad\u653e\u7ed3\u679c") },
                        text = {
                            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                                choices.forEach { choice ->
                                    Column(Modifier.fillMaxWidth().clickable { resolveChoice(choice) }.padding(vertical = 8.dp)) {
                                        Text(choice.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (choice.subtitle.isNotBlank()) {
                                            Text(choice.subtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFF607078), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = { TextButton(onClick = { resolveChoice(null) }) { Text("\u53d6\u6d88") } }
                    )
                }
            }
        }
    }

    private suspend fun playEpisode(
        episode: NetworkEpisode,
        allEpisodes: List<NetworkEpisode>,
        seriesTitle: String,
        download: Boolean,
        onBusy: (Boolean) -> Unit,
        onMessage: (String) -> Unit
    ) {
        val token = ++resolveToken
        onBusy(true)
        onMessage("")
        // A parser route selected while playing the previous video applies to
        // that playback session. New selections start with automatic routing.
        NetworkParseSources.setAutomatic(this@NetworkDetailActivity)
        try {
            val searchSite = siteForIntent()
            val site = NetworkCatalog.officialSiteForUrl(episode.pageUrl) ?: searchSite
            val resolved = withContext(Dispatchers.IO) {
                NetworkMediaResolver.resolve(this@NetworkDetailActivity, site, episode, seriesTitle)
            }
            if (token != resolveToken) return
            val resolvedSiteId = when (resolved) {
                is ResolvedMedia.Direct -> resolved.providerSiteId
                is ResolvedMedia.NeedsScript -> resolved.providerSiteId
                is ResolvedMedia.Empty -> ""
            }
            val playbackSite = NetworkSites.load(this@NetworkDetailActivity).firstOrNull { it.id == resolvedSiteId }
                ?: NetworkSites.defaults.firstOrNull { it.id == resolvedSiteId }
                ?: site
            val resolvedEpisodeUrl = when (resolved) {
                is ResolvedMedia.Direct -> resolved.providerEpisodeUrl
                is ResolvedMedia.NeedsScript -> resolved.pageUrl
                is ResolvedMedia.Empty -> ""
            }.ifBlank { episode.pageUrl }
            val playbackEpisode = episode.copy(pageUrl = resolvedEpisodeUrl)
            if (resolved is ResolvedMedia.Empty) {
                if (download) onMessage(resolved.reason)
                else showPlaybackMessage(resolved.reason, playbackEpisode, seriesTitle, playbackSite)
                return
            }
            val title = NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = searchSite.id == "wsyzy")
            if (resolved is ResolvedMedia.NeedsScript) {
                if (download) {
                    onMessage("该站点尚未提供可下载的公开媒体地址。")
                    return
                }
                startActivity(
                    Intent(this, NetworkWebPlayerActivity::class.java)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_URL, resolved.pageUrl)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_TITLE, title)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_SERIES_TITLE, seriesTitle)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_SITE, playbackSite.name)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_SITE_ID, playbackSite.id)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_REFERER, playbackEpisode.pageUrl)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_PROVIDER_EPISODE_URL, playbackEpisode.pageUrl)
                        .putExtra(NetworkWebPlayerActivity.EXTRA_SELECTED_PARSE_SOURCE_ID, NetworkParseSources.explicitlySelectedId(this@NetworkDetailActivity).orEmpty())
                        .putExtra(NetworkWebPlayerActivity.EXTRA_POSTER, intent.getStringExtra(EXTRA_POSTER).orEmpty())
                        .putExtra(NetworkWebPlayerActivity.EXTRA_EPISODES, NetworkEpisodeJson.encode(allEpisodes))
                        .putExtra(NetworkWebPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
                        .putStringArrayListExtra(
                            NetworkWebPlayerActivity.EXTRA_FALLBACK_URLS,
                            ArrayList(NetworkParseSources.fallbackWebPages(this@NetworkDetailActivity, playbackEpisode.pageUrl, playbackSite.id))
                        )
                )
                return
            }
            val direct = resolved as ResolvedMedia.Direct
            val mediaUrl = direct.url
            val playable = NetworkVideo(episode.id, title, playbackEpisode.pageUrl, intent.getStringExtra(EXTRA_POSTER).orEmpty(), mediaUrl = mediaUrl)
            if (download) {
                NetworkDownloads.enqueue(this, playable, playbackSite.name, direct.headers)
                onMessage("\u5df2\u52a0\u5165\u4e0b\u8f7d\u4efb\u52a1")
            } else {
                val record = NetworkRecord(episode.id, title, mediaUrl, playbackSite.name, playable.poster)
                NetworkLibrary.addToPlaylist(this, record)
                NetworkLibrary.recordHistory(this, record)
                startActivity(
                    networkResolvedMediaPlayerIntent(
                        context = this,
                        site = playbackSite,
                        episode = playbackEpisode,
                        seriesTitle = seriesTitle,
                        episodes = allEpisodes,
                        poster = playable.poster,
                        media = direct
                    )
                )
            }
        } catch (error: Exception) {
            val message = error.localizedMessage ?: "解析播放地址失败，请重试或返回剧集列表"
            if (download) onMessage(message) else showPlaybackMessage(message, episode, seriesTitle, NetworkCatalog.officialSiteForUrl(episode.pageUrl) ?: siteForIntent())
        } finally {
            if (token == resolveToken) onBusy(false)
        }
    }

    private fun showPlaybackMessage(reason: String, episode: NetworkEpisode, seriesTitle: String, site: NetworkSite = siteForIntent()) {
        startActivity(Intent(this, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, "")
            .putExtra(NetworkPlayerActivity.EXTRA_PARSER_PENDING, true)
            .putExtra(NetworkPlayerActivity.EXTRA_RESOLUTION_MESSAGE, reason)
            .putExtra(NetworkPlayerActivity.EXTRA_RESOLUTION_TERMINAL, true)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, NetworkEpisodeDisplay.title(seriesTitle, episode, preferSelectedSeries = site.id == "wsyzy"))
            .putExtra(NetworkPlayerActivity.EXTRA_SERIES_TITLE, seriesTitle)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, site.name)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, site.id)
            .putExtra(NetworkPlayerActivity.EXTRA_POSTER, intent.getStringExtra(EXTRA_POSTER).orEmpty())
            .putExtra(NetworkPlayerActivity.EXTRA_CURRENT_EPISODE_ID, episode.id)
            .putExtra(NetworkPlayerActivity.EXTRA_EPISODES, NetworkEpisodeJson.encode(emptyList())))
    }

    /** 云端资源库命中多个结果时暂停解析，等待用户在弹窗中选择（对应脚本的 askChoice 面板）。 */
    private suspend fun chooseCloud(items: List<CloudChoice>): CloudChoice? {
        val result = CompletableDeferred<CloudChoice?>()
        withContext(Dispatchers.Main) {
            choiceResult = result
            cloudChoices.value = items
        }
        return result.await()
    }

    private fun resolveChoice(choice: CloudChoice?) {
        val result = choiceResult ?: return
        choiceResult = null
        cloudChoices.value = emptyList()
        if (choice == null) {
            result.completeExceptionally(IllegalStateException("\u5df2\u53d6\u6d88\u9009\u62e9\u64ad\u653e\u7ed3\u679c"))
        } else {
            result.complete(choice)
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
        const val EXTRA_VIP_REQUIRED = "network-detail-vip-required"
        const val EXTRA_EPISODE_COUNT = "network-detail-episode-count"
        const val EXTRA_EPISODES = "network-detail-episodes"
        const val EXTRA_EPISODE_COLLECTION_ID = "network-detail-episode-collection-id"
        const val EXTRA_IS_SUPPLEMENTARY = "network-detail-is-supplementary"
        const val EXTRA_SITE_ID = "network-detail-site-id"
        const val EXTRA_SEARCH_SITE_ID = "network-detail-search-site-id"
        const val EXTRA_AUTO_DOWNLOAD = "network-detail-auto-download"
    }
}
