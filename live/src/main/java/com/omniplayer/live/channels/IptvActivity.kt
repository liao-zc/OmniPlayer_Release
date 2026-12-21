package com.omniplayer.live

import com.omniplayer.live.model.*
import com.omniplayer.core.*
import com.omniplayer.core.ui.useDarkSystemBarIconsOnEdgeToEdge
import com.omniplayer.live.source.IptvRefreshProgressEstimator
import com.omniplayer.live.channels.IptvChannelLogo
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.shadow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withPermit
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

val iptvTeal = Color(0xFF087F79)

@OptIn(ExperimentalMaterial3Api::class)
class IptvActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useDarkSystemBarIconsOnEdgeToEdge()
        setContent {
            AppTheme(colorScheme = lightColorScheme(primary = iptvTeal)) {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                var sources by remember { mutableStateOf(emptyList<IptvSource>()) }
                var selectedSource by rememberSaveable { mutableStateOf("") }
                var initialized by remember { mutableStateOf(false) }
                var channels by remember { mutableStateOf(emptyList<IptvChannel>()) }
                var refreshedAt by remember { mutableLongStateOf(0L) }
                var loading by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
                var group by remember { mutableStateOf("全部") }
                var favoritesOnly by remember { mutableStateOf(false) }
                var favorites by remember { mutableStateOf(emptySet<String>()) }
                var savedFavorites by remember { mutableStateOf(emptyList<IptvChannel>()) }
                var watchHistory by remember { mutableStateOf(emptyList<IptvWatch>()) }
                var managingFavorites by remember { mutableStateOf(false) }
                var selectedFavoriteIds by remember { mutableStateOf(emptySet<String>()) }
                var showHistory by remember { mutableStateOf(false) }
                var managingHistory by remember { mutableStateOf(false) }
                var selectedHistoryIds by remember { mutableStateOf(emptySet<String>()) }
                var historyRevision by remember { mutableIntStateOf(0) }
                var query by remember { mutableStateOf("") }
                var speeds by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
                var sourceMenu by remember { mutableStateOf(false) }
                val speedSemaphore = remember { kotlinx.coroutines.sync.Semaphore(3) }
                val lifecycleOwner = LocalLifecycleOwner.current
                val refreshStates by IptvRefreshController.states.collectAsState()
                val selectedRefreshUrl = sources.firstOrNull { it.name == selectedSource }?.url.orEmpty()
                val refreshState = refreshStates[selectedRefreshUrl] ?: IptvRefreshSnapshot()

                fun loadPlaylist(source: IptvSource? = null, replaceActive: Boolean = false) {
                    val target = source ?: sources.firstOrNull { it.name == selectedSource } ?: sources.firstOrNull() ?: return
                    loading = true; error = ""
                    speeds = emptyMap()
                    IptvRefreshController.request(context, target, replaceActive)
                }

                LaunchedEffect(refreshState.requestId, refreshState.running, refreshState.finished, selectedSource, sources) {
                    val target = sources.firstOrNull { it.name == selectedSource } ?: return@LaunchedEffect
                    if (refreshState.sourceUrl != target.url) return@LaunchedEffect
                    loading = refreshState.running
                    if (refreshState.finished) {
                        refreshState.channels?.let {
                            channels = it
                            refreshedAt = refreshState.refreshedAt
                            group = "全部"
                        }
                        error = refreshState.error
                    }
                }

                LaunchedEffect(Unit) {
                    sources = withContext(Dispatchers.IO) { IptvStore.sources(context) }
                    if (selectedSource.isBlank()) {
                        selectedSource = withContext(Dispatchers.IO) {
                            IptvStore.selectedSource(context)?.takeIf { saved -> sources.any { it.name == saved } } ?: sources.firstOrNull()?.name.orEmpty()
                        }
                    }
                    favorites = withContext(Dispatchers.IO) { IptvStore.favorites(context) }
                    savedFavorites = withContext(Dispatchers.IO) { IptvStore.favoriteChannels(context) }
                    watchHistory = withContext(Dispatchers.IO) { IptvStore.watchHistory(context) }
                    val target = sources.firstOrNull { it.name == selectedSource }
                    refreshedAt = target?.let { IptvStore.playlistRefresh(context, it.url) } ?: 0L
                    val cached = target?.let { withContext(Dispatchers.IO) { IptvStore.cachedPlaylist(context, it.url).filter(IptvStore::isValidChannel) } }.orEmpty()
                    channels = cached
                    if (target != null && IptvStore.needsInitialPlaylistRefresh(cached, target.optimizeChannelList)) loadPlaylist(target)
                    initialized = true
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME && initialized) scope.launch {
                        val latest = withContext(Dispatchers.IO) { IptvStore.sources(context) }
                        sources = latest
                        if (latest.none { it.name == selectedSource }) {
                            val fallback = latest.firstOrNull()
                            selectedSource = fallback?.name.orEmpty()
                            if (fallback != null) {
                                withContext(Dispatchers.IO) { IptvStore.selectSource(context, fallback.name) }
                                val cached = withContext(Dispatchers.IO) { IptvStore.cachedPlaylist(context, fallback.url).filter(IptvStore::isValidChannel) }
                                if (selectedSource == fallback.name) channels = cached
                                if (IptvStore.needsInitialPlaylistRefresh(cached, fallback.optimizeChannelList)) loadPlaylist(fallback)
                            } else channels = emptyList()
                            speeds = emptyMap()
                            group = "全部"
                        }
                        favorites = withContext(Dispatchers.IO) { IptvStore.favorites(context) }
                        savedFavorites = withContext(Dispatchers.IO) { IptvStore.favoriteChannels(context) }
                    } }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }
                BackHandler(enabled = !sourceMenu) { finish() }

                LaunchedEffect(historyRevision) { watchHistory = withContext(Dispatchers.IO) { IptvStore.watchHistory(context) } }
                val channelCatalog = when { showHistory -> watchHistory.map { it.channel }; favoritesOnly -> savedFavorites; else -> channels }.distinctBy { it.id }
                val groups = remember(channelCatalog) {
                    listOf("全部") + channelCatalog.map { it.group }.distinct().filterNot { it == "全部" }.sorted()
                }
                val visible = remember(channelCatalog, group, query) {
                    channelCatalog.filter { (group == "全部" || it.group == group) && (query.isBlank() || it.name.contains(query, true)) }
                }

                Scaffold(containerColor = DisplaySettings.background(context), topBar = {
                    TopAppBar(
                        title = { Text("电视直播", fontWeight = FontWeight.Bold, color = Color.Black) },
                        navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回", tint = Color.Black) } },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = DisplaySettings.background(context)),
                        actions = {
                            IconButton(onClick = { showHistory = !showHistory; managingHistory = false; selectedHistoryIds = emptySet(); group = "全部" }) { Icon(Icons.Default.History, if (showHistory) "返回频道列表" else "观看历史", tint = Color.Black) }
                            IconButton(onClick = { loadPlaylist(replaceActive = true) }, enabled = initialized) { Icon(Icons.Default.Refresh, "刷新直播源", tint = Color.Black) }
                            IconButton(onClick = { startActivity(Intent(this@IptvActivity, IptvSettingsActivity::class.java)) }) { Icon(Icons.Default.Settings, "直播源设置", tint = Color.Black) }
                        })
                }) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp)) {
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.weight(1.1f).height(48.dp)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp),
                                singleLine = true,
                                textStyle = MaterialTheme.typography.labelLarge.copy(color = Color.Black),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorationBox = { innerTextField ->
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                                        if (query.isEmpty()) Text(
                                            if (showHistory) "搜索记录" else "搜索频道",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.Black
                                        )
                                        innerTextField()
                                    }
                                }
                            )
                            Box(Modifier.weight(0.94f)) {
                                OutlinedButton(
                                    onClick = { sourceMenu = true },
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                    enabled = initialized && !favoritesOnly && !showHistory,
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp)
                                ) { Text(if (showHistory) "观看历史" else if (favoritesOnly) "我的收藏" else selectedSource, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, color = iptvTeal) }
                                DropdownMenu(sourceMenu, { sourceMenu = false }) { sources.forEach { src -> DropdownMenuItem(text = { Text(src.name, color = Color.Black) }, onClick = {
                                    IptvStore.selectSource(context, src.name)
                                    selectedSource = src.name
                                    speeds = emptyMap(); group = "全部"; sourceMenu = false
                                    scope.launch {
                                        val cached = withContext(Dispatchers.IO) { IptvStore.cachedPlaylist(context, src.url).filter(IptvStore::isValidChannel) }
                                        if (selectedSource == src.name) {
                                            channels = cached
                                            refreshedAt = IptvStore.playlistRefresh(context, src.url)
                                            loadPlaylist(src)
                                        }
                                    }
                                }) } }
                            }
                            if (!showHistory) FilterChip(
                                selected = favoritesOnly,
                                onClick = { favoritesOnly = !favoritesOnly },
                                modifier = Modifier.height(48.dp),
                                label = { Text(if (favoritesOnly) "已收藏" else "收藏", style = MaterialTheme.typography.labelLarge, maxLines = 1, color = Color.Black) },
                                colors = FilterChipDefaults.filterChipColors(labelColor = Color.Black, selectedLabelColor = Color.Black)
                            ) else Spacer(Modifier.width(64.dp))
                        }
                        if (showHistory) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!managingHistory) OutlinedButton(onClick = { managingHistory = true; selectedHistoryIds = emptySet() }) { Text("管理历史") }
                            else {
                                TextButton(onClick = { selectedHistoryIds = if (selectedHistoryIds.size == watchHistory.size) emptySet() else watchHistory.map { it.channel.id }.toSet() }) { Text(if (selectedHistoryIds.size == watchHistory.size) "取消全选" else "全选") }
                                Button(onClick = { IptvStore.removeWatchHistory(context, selectedHistoryIds); historyRevision++; selectedHistoryIds = emptySet(); managingHistory = false }, enabled = selectedHistoryIds.isNotEmpty()) { Text("删除 (${selectedHistoryIds.size})") }
                                TextButton(onClick = { managingHistory = false; selectedHistoryIds = emptySet() }) { Text("完成") }
                            }
                        }
                        if (favoritesOnly && !showHistory) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!managingFavorites) {
                                OutlinedButton(onClick = { managingFavorites = true; selectedFavoriteIds = emptySet() }) { Text("管理收藏") }
                            } else {
                                TextButton(onClick = {
                                    selectedFavoriteIds = if (selectedFavoriteIds.size == savedFavorites.size) emptySet() else savedFavorites.map { it.id }.toSet()
                                }) { Text(if (selectedFavoriteIds.size == savedFavorites.size) "取消全选" else "全选") }
                                Button(onClick = {
                                    val deleting = savedFavorites.filter { it.id in selectedFavoriteIds }
                                    deleting.forEach { IptvStore.setFavorite(context, it, false) }
                                    favorites = IptvStore.favorites(context)
                                    savedFavorites = IptvStore.favoriteChannels(context)
                                    selectedFavoriteIds = emptySet()
                                    managingFavorites = false
                                }, enabled = selectedFavoriteIds.isNotEmpty()) { Text("删除 (${selectedFavoriteIds.size})") }
                                TextButton(onClick = { managingFavorites = false; selectedFavoriteIds = emptySet() }) { Text("完成") }
                            }
                        }
                        if (!showHistory && !favoritesOnly) {
                            val refreshLabel = if (refreshedAt > 0L) SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }.format(Date(refreshedAt)) else "暂无"
                            Text("最后刷新：$refreshLabel · 频道：${channels.size}", style = MaterialTheme.typography.labelSmall, color = iptvTeal, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
                        }
                        if (loading) {
                            val targetProgress = if (refreshState.total > 0) {
                                (refreshState.checked.toFloat() / refreshState.total).coerceIn(0f, 1f)
                            } else 0f
                            val progress by animateFloatAsState(
                                targetValue = targetProgress,
                                animationSpec = tween(durationMillis = 700),
                                label = "iptvRefreshProgress"
                            )
                            val remainingMs = IptvRefreshProgressEstimator.remainingMs(
                                rate = refreshState.progressRate,
                                checked = refreshState.checked,
                                total = refreshState.total,
                                nowElapsedMs = android.os.SystemClock.elapsedRealtime()
                            )
                            if (refreshState.total > 0) {
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            val refreshHint = when (refreshState.phase) {
                                "准备刷新" -> "正在启动后台刷新服务。"
                                "连接直播源" -> "正在连接并读取「${refreshState.sourceName}」订阅地址。首次响应可能需要一些时间。"
                                "解析订阅" -> "订阅已读取，正在解析频道和直播地址。"
                                "检测直播源" -> "正在逐条检查直播源是否可访问，并按响应速度选择线路。"
                                "读取频道列表" -> "频道优化已关闭，正在载入订阅中启用的频道。"
                                else -> "刷新仍在后台运行，离开此页面不会中断。"
                            }
                            Text(
                                refreshHint,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Black
                            )
                            if (refreshState.total > 0) {
                                val eta = remainingMs?.let { remaining ->
                                    val seconds = (remaining / 1_000L).coerceAtLeast(1L)
                                    if (seconds >= 60L) "，预计剩余 ${seconds / 60} 分 ${seconds % 60} 秒" else "，预计剩余 $seconds 秒"
                                }.orEmpty()
                                Text(
                                    "${refreshState.phase}：${refreshState.checked}/${refreshState.total}（${(progress * 100).toInt()}%）$eta",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.Black
                                )
                            }
                        }
                        if (refreshState.sourceUrl == sources.firstOrNull { it.name == selectedSource }?.url &&
                            refreshState.notice.isNotBlank()
                        ) {
                            Text(
                                refreshState.notice,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Black,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                        LazyRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(groups, key = { it }) { item ->
                                FilterChip(
                                    selected = group == item,
                                    onClick = { group = if (group == item) "全部" else item },
                                    modifier = Modifier.height(32.dp),
                                    label = { Text(item, style = MaterialTheme.typography.labelLarge) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = Color.Transparent,
                                        labelColor = Color.Black,
                                        selectedContainerColor = Color(0xFFE5E7EB),
                                        selectedLabelColor = Color.Black
                                    )
                                )
                            }
                        }
                        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
                        if (!loading && visible.isEmpty() && error.isBlank()) Text(if (showHistory) "还没有观看记录" else if (favoritesOnly) "还没有收藏频道" else "没有匹配的频道", modifier = Modifier.padding(20.dp), color = Color.Black)
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                            items(visible, key = { it.id }) { channel ->
                                val saved = channel.id in favorites
                                LaunchedEffect(channel.id) {
                                    if (speeds[channel.id] == null) {
                                        speeds = speeds + (channel.id to "测速中…")
                                        val result = withContext(Dispatchers.IO) { speedSemaphore.withPermit { measureConnection(channel.url) } }
                                        speeds = speeds + (channel.id to result)
                                    }
                                }
                                Card(Modifier.fillMaxWidth().clickable {
                                    if (showHistory && managingHistory) {
                                        selectedHistoryIds = if (channel.id in selectedHistoryIds) selectedHistoryIds - channel.id else selectedHistoryIds + channel.id
                                    } else if (favoritesOnly && managingFavorites) {
                                        selectedFavoriteIds = if (channel.id in selectedFavoriteIds) selectedFavoriteIds - channel.id else selectedFavoriteIds + channel.id
                                    } else {
                                        IptvSession.channels = channels
                                        startActivity(Intent(this@IptvActivity, IptvPlayerActivity::class.java)
                                            .putExtra("channel-name", channel.name)
                                            .putExtra("channel-url", channel.url)
                                            .putExtra("channel-id", channel.id)
                                            .putExtra("channel-legacy-id", channel.legacyId)
                                            .putExtra("channel-logo", channel.logo)
                                            .putExtra("group", channel.group)
                                            .putExtra("source-url", sources.firstOrNull { it.name == selectedSource }?.url.orEmpty())
                                            .putExtra("channel-mime-type", channel.streamMimeType)
                                            .putExtra("channel-has-video", channel.hasVideo?.toString())
                                            .putExtra("channel-has-audio", channel.hasAudio?.toString()))
                                    }
                                }, shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        IptvChannelLogo(channel.name, channel.logo, Modifier.size(48.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(channel.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = Color.Black)
                                            Text(channel.group, style = MaterialTheme.typography.bodySmall, color = Color.Black)
                                            val historyTime = watchHistory.firstOrNull { it.channel.id == channel.id }?.watchedAt
                                            val detail = if (showHistory && historyTime != null) {
                                                "观看于 ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(historyTime))}"
                                            } else {
                                                speeds[channel.id]?.takeIf { it.startsWith("连接响应：") || it.startsWith("连接失败：") }
                                            }
                                            if (detail != null) Text(
                                                detail,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (detail.startsWith("连接失败：")) MaterialTheme.colorScheme.error else iptvTeal
                                            )
                                        }
                                        if (showHistory && managingHistory) {
                                            Checkbox(checked = channel.id in selectedHistoryIds, onCheckedChange = { checked -> selectedHistoryIds = if (checked) selectedHistoryIds + channel.id else selectedHistoryIds - channel.id })
                                        } else if (!showHistory) TextButton(onClick = {
                                            scope.launch {
                                                speeds = speeds + (channel.id to "测速中…")
                                                val result = withContext(Dispatchers.IO) { speedSemaphore.withPermit { measureConnection(channel.url) } }
                                                speeds = speeds + (channel.id to result)
                                            }
                                        }) { Text("测速", color = iptvTeal) }
                                        if (favoritesOnly && managingFavorites && !showHistory) {
                                            Checkbox(checked = channel.id in selectedFavoriteIds, onCheckedChange = { checked ->
                                                selectedFavoriteIds = if (checked) selectedFavoriteIds + channel.id else selectedFavoriteIds - channel.id
                                            })
                                        } else if (!showHistory) IconButton(onClick = { IptvStore.setFavorite(context, channel, !saved); favorites = IptvStore.favorites(context); savedFavorites = IptvStore.favoriteChannels(context) }) {
                                            Icon(if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (saved) "从收藏中删除" else "收藏", tint = if (saved) Color(0xFFE53935) else Color.Gray)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
