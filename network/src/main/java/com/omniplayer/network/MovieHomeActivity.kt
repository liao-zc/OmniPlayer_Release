package com.omniplayer.network

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Delete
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
import androidx.lifecycle.lifecycleScope
import com.omniplayer.network.model.NetworkRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MovieHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF087F79))) {
                val sources = remember { MovieSources.load(this@MovieHomeActivity).filter { it.enabled } }
                var selected by remember { mutableStateOf(sources.firstOrNull()) }
                var query by remember { mutableStateOf("") }
                var rows by remember { mutableStateOf(emptyList<MovieItem>()) }
                var busy by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf("") }
                var section by remember { mutableStateOf("推荐") }
                val scope = rememberCoroutineScope()

                fun load(keyword: String = "") {
                    val source = selected ?: run { error = "请先在影播设置中添加接口源"; return }
                    busy = true; error = ""
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { MovieCatalog.fetch(source, keyword) } }
                            .onSuccess { rows = it; if (it.isEmpty()) error = "接口没有返回影视内容" }
                            .onFailure { rows = emptyList(); error = it.localizedMessage ?: "接口请求失败" }
                        busy = false
                    }
                }

                LaunchedEffect(selected?.id) { rows = emptyList(); load() }
                Column(Modifier.fillMaxSize().background(Color(0xFFF3F7F8)).safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth().height(56.dp).background(Color.White).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("影视播放", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { section = "收藏"; rows = MovieLibrary.favorites(this@MovieHomeActivity).map { it.asMovie() } }) { Icon(Icons.Default.Favorite, null); Text("收藏") }
                        TextButton(onClick = { section = "历史"; rows = MovieLibrary.history(this@MovieHomeActivity).map { it.asMovie() } }) { Icon(Icons.Default.History, null); Text("历史") }
                        IconButton(onClick = { startActivity(Intent(this@MovieHomeActivity, MovieSettingsActivity::class.java)) }) { Icon(Icons.Default.Settings, "影播设置") }
                    }
                    Row(Modifier.fillMaxWidth().background(Color(0xFF087F79)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(query, { query = it }, Modifier.weight(1f).heightIn(min = 58.dp), singleLine = true,
                            placeholder = { Text("搜索影视，如：蜘蛛侠") }, shape = RoundedCornerShape(18.dp),
                            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { section = "推荐"; load(query.trim()) })
                        )
                        IconButton(onClick = { section = "推荐"; load(query.trim()) }) { Icon(Icons.Default.Search, "搜索", tint = Color.White) }
                    }
                    Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("接口源", color = Color(0xFF455A64))
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            TextButton(onClick = { expanded = true }) { Text(selected?.name ?: "未配置") }
                            DropdownMenu(expanded, { expanded = false }) {
                                sources.forEach { source -> DropdownMenuItem(text = { Text(source.name) }, onClick = { selected = source; expanded = false }) }
                            }
                        }
                        Text("· $section", Modifier.weight(1f), color = Color(0xFF78909C))
                        TextButton(onClick = { load() }) { Text("推荐") }
                        TextButton(onClick = { section = "片单"; rows = MovieLibrary.playlist(this@MovieHomeActivity).map { it.asMovie() } }) { Text("片单") }
                    }
                    when {
                        busy -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        error.isNotBlank() && section == "推荐" -> Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Text(error, color = MaterialTheme.colorScheme.error) }
                        else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            items(rows, key = { "${it.sourceUrl}-${it.id}" }) { movie ->
                                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f).clickable {
                                            if (section == "历史") play(movie.sourceUrl, movie.title, movie.sourceName, movie.poster)
                                            else scope.launch {
                                                val detailed = withContext(Dispatchers.IO) { runCatching { MovieCatalog.details(movie) }.getOrDefault(movie) }
                                                open(detailed)
                                            }
                                        }.padding(15.dp)) {
                                            Text(movie.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                            Spacer(Modifier.height(4.dp))
                                            Text("${movie.sourceName}${if (movie.playUrls.isNotEmpty()) " · ${movie.playUrls.size} 条线路" else ""}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF78909C))
                                        }
                                        if (section in setOf("收藏", "历史", "片单")) IconButton(onClick = {
                                            val key = when (section) { "收藏" -> NetworkLibrary.FAVORITES_KEY; "历史" -> NetworkLibrary.HISTORY_KEY; else -> NetworkLibrary.PLAYLIST_KEY }
                                            NetworkLibrary.remove(this@MovieHomeActivity, key, movie.id)
                                            rows = when (section) {
                                                "收藏" -> MovieLibrary.favorites(this@MovieHomeActivity).map { it.asMovie() }
                                                "历史" -> MovieLibrary.history(this@MovieHomeActivity).map { it.asMovie() }
                                                else -> MovieLibrary.playlist(this@MovieHomeActivity).map { it.asMovie() }
                                            }
                                        }) { Icon(Icons.Default.Delete, "删除记录") }
                                    }
                                }
                            }
                            if (rows.isEmpty() && !busy) item { Text(error.ifBlank { "暂无内容" }, Modifier.padding(20.dp)) }
                        }
                    }
                }
            }
        }
    }

    private fun open(movie: MovieItem) {
        val episodes = MovieCatalog.episodes(movie)
        if (episodes.isEmpty()) {
            android.widget.Toast.makeText(this, "当前源未提供标准播放线路", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val choices = episodes.map { it.first to it.second.substringBefore('|') }
        android.app.AlertDialog.Builder(this)
            .setTitle(movie.title)
            .setItems(choices.map { "${it.first} · ${it.second}" }.toTypedArray()) { _, index ->
                val episode = episodes[index].second
                val title = episode.substringBefore('|')
                val media = episode.substringAfter('|')
                val record = NetworkRecord(movie.id, movie.title, media, movie.sourceName, movie.poster)
                MovieLibrary.addHistory(this, record)
                startActivity(Intent(this, NetworkPlayerActivity::class.java)
                    .putExtra(NetworkPlayerActivity.EXTRA_URL, media)
                    .putExtra(NetworkPlayerActivity.EXTRA_TITLE, "$title · ${movie.title}")
                    .putExtra(NetworkPlayerActivity.EXTRA_SERIES_TITLE, movie.title)
                    .putExtra(NetworkPlayerActivity.EXTRA_SITE, movie.sourceName)
                    .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "movie-cms")
                    .putExtra(NetworkPlayerActivity.EXTRA_POSTER, movie.poster))
            }
            .setNeutralButton("收藏") { _, _ -> MovieLibrary.addFavorite(this, NetworkRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster)) }
            .setNegativeButton("加入片单") { _, _ -> MovieLibrary.addToPlaylist(this, NetworkRecord(movie.id, movie.title, movie.sourceUrl, movie.sourceName, movie.poster)) }
            .show()
    }

    private fun play(url: String, title: String, source: String, poster: String) {
        startActivity(Intent(this, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_URL, url)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, source)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "movie-cms")
            .putExtra(NetworkPlayerActivity.EXTRA_POSTER, poster))
    }
}

private fun NetworkRecord.asMovie() = MovieItem(id, title, poster, siteName, url)
