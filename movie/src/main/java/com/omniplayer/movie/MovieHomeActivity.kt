package com.omniplayer.movie

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.omniplayer.core.media.PlaybackGatewayRegistry
import com.omniplayer.core.media.PlaybackRequest
import com.omniplayer.core.ui.OmniBottomNavigation
import com.omniplayer.core.ui.OmniNavigationIcons
import com.omniplayer.core.ui.OmniNavigationItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class MovieTab { Browse, Tasks, Favorites, History }

class MovieHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                var sources by remember { mutableStateOf(MovieSources.load(this@MovieHomeActivity).filter { it.enabled }) }
                var selected by remember { mutableStateOf(MovieSources.selected(this@MovieHomeActivity, sources)) }
                var query by remember { mutableStateOf("") }
                var rows by remember { mutableStateOf(emptyList<MovieItem>()) }
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
                var tab by remember { mutableStateOf(MovieTab.Browse) }
                var showSources by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()

                fun load(keyword: String = "") {
                    val source = selected ?: run {
                        rows = emptyList()
                        error = "请先在影播设置中添加并启用接口源"
                        return
                    }
                    busy = true
                    error = ""
                    tab = MovieTab.Browse
                    scope.launch {
                        val result = runCatching { withContext(Dispatchers.IO) { MovieCatalog.fetch(source, keyword) } }
                        result.onSuccess { found ->
                            rows = found
                            if (found.isEmpty()) error = "${source.name} 暂无推荐内容，试试搜索或切换接口源"
                        }.onFailure {
                            rows = emptyList()
                            error = "${source.name} 加载失败：${it.localizedMessage ?: "请检查网络"}"
                        }
                        busy = false
                    }
                }

                fun showLibrary(target: MovieTab) {
                    tab = target
                    error = ""
                    rows = when (target) {
                        MovieTab.Tasks -> MovieLibrary.playlist(this@MovieHomeActivity).map { it.asMovie() }
                        MovieTab.Favorites -> MovieLibrary.favorites(this@MovieHomeActivity).map { it.asMovie() }
                        MovieTab.History -> MovieLibrary.history(this@MovieHomeActivity).map { it.asMovie() }
                        MovieTab.Browse -> rows
                    }
                }

                LaunchedEffect(selected?.id) {
                    rows = emptyList()
                    load()
                }
                BackHandler(enabled = tab != MovieTab.Browse) { showLibrary(MovieTab.Browse) }

                Scaffold(
                    containerColor = Color(0xFFF3F7F8),
                    topBar = {
                        Column {
                            Row(
                                Modifier.fillMaxWidth().height(56.dp).background(Color.White).padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { if (tab == MovieTab.Browse) finish() else showLibrary(MovieTab.Browse) }) {
                                    Icon(Icons.Default.ArrowBack, "返回")
                                }
                                Text("影视播放", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                IconButton(onClick = { startActivity(Intent(this@MovieHomeActivity, MovieSettingsActivity::class.java)) }) {
                                    Icon(Icons.Default.Settings, "影播设置")
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().background(Color(0xFF087F79)).padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    modifier = Modifier.weight(1f).heightIn(min = 58.dp),
                                    singleLine = true,
                                    placeholder = { Text("搜索影视，如：蜘蛛侠") },
                                    shape = RoundedCornerShape(18.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        unfocusedContainerColor = Color.White,
                                        focusedContainerColor = Color.White
                                    ),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { load(query.trim()) })
                                )
                                IconButton(onClick = { load(query.trim()) }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Default.Search, "搜索", tint = Color.White)
                                }
                                Box {
                                    IconButton(
                                        onClick = {
                                            sources = MovieSources.load(this@MovieHomeActivity).filter { it.enabled }
                                            selected = MovieSources.selected(this@MovieHomeActivity, sources)
                                            showSources = true
                                        },
                                        modifier = Modifier.size(48.dp)
                                    ) { Icon(Icons.Default.MoreVert, "选择影视接口源", tint = Color.White) }
                                    DropdownMenu(expanded = showSources, onDismissRequest = { showSources = false }) {
                                        sources.forEach { source ->
                                            DropdownMenuItem(
                                                text = { Text(source.name) },
                                                leadingIcon = { RadioButton(selected?.id == source.id, onClick = null) },
                                                onClick = {
                                                    MovieSources.select(this@MovieHomeActivity, source.id)
                                                    selected = source
                                                    showSources = false
                                                }
                                            )
                                        }
                                        if (sources.isEmpty()) DropdownMenuItem(
                                            text = { Text("管理接口源") },
                                            onClick = {
                                                showSources = false
                                                startActivity(Intent(this@MovieHomeActivity, MovieSettingsActivity::class.java))
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    },
                    bottomBar = {
                        OmniBottomNavigation(
                            listOf(
                                OmniNavigationItem("播放", OmniNavigationIcons.Play, tab == MovieTab.Browse) { load(query.trim()) },
                                OmniNavigationItem("任务", OmniNavigationIcons.Tasks, tab == MovieTab.Tasks) { showLibrary(MovieTab.Tasks) },
                                OmniNavigationItem("收藏", OmniNavigationIcons.Favorites, tab == MovieTab.Favorites) { showLibrary(MovieTab.Favorites) },
                                OmniNavigationItem("历史", OmniNavigationIcons.History, tab == MovieTab.History) { showLibrary(MovieTab.History) }
                            )
                        )
                    }
                ) { insets ->
                    when {
                        busy -> Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        tab == MovieTab.Browse && error.isNotBlank() -> Column(
                            Modifier.fillMaxSize().padding(insets).padding(horizontal = 24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { load(query.trim()) }) { Text(if (query.isBlank()) "刷新推荐" else "重新搜索") }
                            TextButton(onClick = { showSources = true }) { Text("切换接口源") }
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize().padding(insets),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            if (tab == MovieTab.Browse) item(key = "movie-feed-label") {
                                Text(
                                    if (query.isBlank()) "${selected?.name ?: "接口源"} · 实时推荐" else "搜索结果 · ${selected?.name ?: "接口源"}",
                                    Modifier.padding(start = 4.dp, bottom = 2.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color(0xFF607D8B)
                                )
                            }
                            items(rows, key = { "${it.sourceUrl}-${it.id}" }) { movie ->
                                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(
                                            Modifier.weight(1f).clickable {
                                                if (tab == MovieTab.History) play(movie.sourceUrl, movie.title, movie.sourceName, movie.poster)
                                                else scope.launch {
                                                    val detailed = withContext(Dispatchers.IO) {
                                                        runCatching { MovieCatalog.details(movie) }.getOrDefault(movie)
                                                    }
                                                    open(detailed)
                                                }
                                            }.padding(15.dp)
                                        ) {
                                            Text(movie.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                "${movie.sourceName}${if (movie.playUrls.isNotEmpty()) " · ${movie.playUrls.size} 条线路" else ""}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color(0xFF78909C)
                                            )
                                        }
                                        if (tab != MovieTab.Browse) IconButton(onClick = {
                                            val key = when (tab) {
                                                MovieTab.Tasks -> MovieLibrary.PLAYLIST_KEY
                                                MovieTab.Favorites -> MovieLibrary.FAVORITES_KEY
                                                MovieTab.History -> MovieLibrary.HISTORY_KEY
                                                MovieTab.Browse -> return@IconButton
                                            }
                                            MovieLibrary.remove(this@MovieHomeActivity, key, movie.id)
                                            showLibrary(tab)
                                        }) { Icon(Icons.Default.Delete, "删除记录") }
                                    }
                                }
                            }
                            if (rows.isEmpty()) item { Text("暂无记录", Modifier.padding(20.dp), color = Color(0xFF78909C)) }
                        }
                    }
                }
            }
        }
    }

    private fun open(movie: MovieItem) {
        val episodes = MovieCatalog.episodes(movie)
        if (episodes.isEmpty()) {
            android.widget.Toast.makeText(this, "当前源没有可播放线路", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(movie.title)
            .setItems(episodes.map { "${it.first} · ${it.second.substringBefore('|')}" }.toTypedArray()) { _, index ->
                val episode = episodes[index].second
                val title = episode.substringBefore('|')
                val media = episode.substringAfter('|')
                MovieLibrary.addHistory(this, MovieRecord(movie.id, movie.title, media, movie.sourceName, movie.poster))
                play(media, "$title · ${movie.title}", movie.sourceName, movie.poster, movie.title)
            }
            .setNeutralButton("收藏") { _, _ -> MovieLibrary.addFavorite(this, MovieRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster)) }
            .setNegativeButton("加入片单") { _, _ -> MovieLibrary.addToPlaylist(this, MovieRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster)) }
            .show()
    }

    private fun play(url: String, title: String, source: String, poster: String, seriesTitle: String = "") {
        if (!PlaybackGatewayRegistry.play(this, PlaybackRequest(url, title, seriesTitle, source, "movie-cms", poster))) {
            android.widget.Toast.makeText(this, "当前 App 未配置播放器", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

private fun MovieRecord.asMovie() = MovieItem(id, title, poster, sourceName, url)
