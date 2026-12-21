package com.omniplayer

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.omniplayer.core.*
import com.omniplayer.core.ui.useDarkSystemBarIconsOnEdgeToEdge
import com.omniplayer.live.IptvActivity
import com.omniplayer.magnet.MagnetHomeActivity
import com.omniplayer.network.NetworkHomeActivity
import com.omniplayer.movie.MovieHomeActivity
import com.omniplayer.settings.SettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val ink = Color(0xFF14202B)
internal val teal = Color(0xFF087F79)

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {
    internal var startupInitializedForTest = false
        private set
    private var hadAllFilesAccess = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeToMagnet(intent, finishAfterStart = false)
    }

    override fun onResume() {
        super.onResume()
        PendingUpdateInstaller.resume(this)
        val hasAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        if (hasAccess && !hadAllFilesAccess) lifecycleScope.launch {
            (application as OmniPlayerApplication).awaitReady()
            SettingsStore.resetFailedRootMoves()
            withContext(Dispatchers.IO) {
                UserDataBackup.restoreIfNeeded(this@MainActivity)
                SettingsStore.root(this@MainActivity, download = true)
                SettingsStore.root(this@MainActivity, download = false)
            }
        }
        hadAllFilesAccess = hasAccess
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FeatureDownloadDirectories.ensureDefaults(this)
        useDarkSystemBarIconsOnEdgeToEdge()
        UpdateInstallNotice.clear(this)
        if (savedInstanceState == null) PendingUpdateInstaller.resetForAppLaunch()
        hadAllFilesAccess = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        if (routeToMagnet(intent, finishAfterStart = true)) return

        setContent {
            val canvas = DisplaySettings.background(this@MainActivity)
            AppTheme(colorScheme = lightColorScheme(
                primary = teal,
                secondary = Color(0xFF00A89B),
                background = canvas,
                surface = Color.White,
                onBackground = ink,
                onSurface = ink
            )) {
                var availableUpdate by remember { mutableStateOf<AppUpdater.Release?>(null) }
                val lifecycleOwner = LocalLifecycleOwner.current
                LaunchedEffect(Unit) {
                    try {
                        (application as OmniPlayerApplication).awaitReady()
                        val updateState = SettingsStore.prefs(this@MainActivity).getString("update-state", "")
                        if (updateState == "queued" || updateState == "downloading") AppUpdater.resume(this@MainActivity)
                    } finally {
                        startupInitializedForTest = true
                    }
                    delay(1_500L)
                    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        while (true) {
                            val prefs = SettingsStore.prefs(this@MainActivity)
                            if (prefs.getBoolean("auto-update-check", true) && !UpdatePromptGate.promptedThisProcess) {
                                runCatching { AppUpdater.latest(this@MainActivity) }
                                    .onSuccess { release ->
                                        if (release != null) {
                                            UpdatePromptGate.promptedThisProcess = true
                                            availableUpdate = release
                                        }
                                    }
                            }
                            val now = System.currentTimeMillis()
                            val retryAt = maxOf(
                                prefs.getLong("update-release-api-rate-limit-until", 0L),
                                prefs.getLong("update-check-retry-until", 0L)
                            )
                            delay(if (retryAt > now) retryAt - now + 1_000L else 12L * 60 * 60 * 1_000)
                        }
                    }
                }
                Scaffold(
                    containerColor = canvas,
                    topBar = {
                        TopAppBar(
                            title = { Text("OmniPlayer", style = MaterialTheme.typography.titleLarge) },
                            actions = {
                                IconButton(onClick = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }) {
                                    Icon(Icons.Default.Settings, contentDescription = "\u5e94\u7528\u8bbe\u7f6e")
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = canvas)
                        )
                    }
                ) { insets ->
                    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    Column(
                        Modifier.fillMaxSize().padding(insets).then(if (landscape) Modifier else Modifier.verticalScroll(rememberScrollState()))
                            .padding(if (landscape) 12.dp else 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Spacer(Modifier.height(if (landscape) 0.dp else 4.dp))
                        Text("OmniPlayer", style = if (landscape) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = teal)
                        Text("\u4e07\u80fd\u64ad\u653e\u5668", style = MaterialTheme.typography.bodyLarge, color = ink)
                        Spacer(Modifier.height(if (landscape) 0.dp else 12.dp))
                        if (landscape) {
                            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                featureCards(132.dp, true)
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { featureCards(136.dp, false, firstRow = true) }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { featureCards(136.dp, false, firstRow = false) }
                        }
                    }
                }
                availableUpdate?.let { release ->
                    AlertDialog(
                        onDismissRequest = { availableUpdate = null },
                        title = { Text("\u53d1\u73b0 OmniPlayer \u65b0\u7248\u672c${release.version}") },
                        text = { Text(buildString {
                            append("\u4e0b\u8f7d\u66f4\u65b0\u5305\u540e\u4f1a\u6253\u5f00\u7cfb\u7edf\u5b89\u88c5\u786e\u8ba4\u9875\uff1b\u5e94\u7528\u8bbe\u7f6e\u548c\u5df2\u4e0b\u8f7d\u6587\u4ef6\u4f1a\u4fdd\u7559\u3002")
                            if (release.notes.isNotBlank()) { append("\n\n更新说明：\n"); append(release.notes.take(1800)) }
                        }) },
                        confirmButton = { TextButton(onClick = {
                            lifecycleScope.launch(Dispatchers.IO) { runCatching { AppUpdater.enqueue(this@MainActivity, release) } }
                            availableUpdate = null
                        }) { Text("\u4e0b\u8f7d\u5e76\u66f4\u65b0") } },
                        dismissButton = { TextButton(onClick = { availableUpdate = null }) { Text("\u7a0d\u540e") } }
                    )
                }
            }
        }
    }

    @Composable
    private fun RowScope.featureCards(height: androidx.compose.ui.unit.Dp, compact: Boolean, firstRow: Boolean = true) {
        if (firstRow) {
            HomeFeatureCard("\u7535\u89c6\u76f4\u64ad", Icons.Default.Tv, teal, Modifier.weight(1f).height(height), compact = compact) {
                startActivity(Intent(this@MainActivity, IptvActivity::class.java))
            }
            HomeFeatureCard("\u78c1\u529b\u64ad\u653e", null, Color(0xFF7B61A8), Modifier.weight(1f).height(height), compact = compact, symbol = "\uD83E\uDDF2") {
                startActivity(Intent(this@MainActivity, MagnetHomeActivity::class.java))
            }
            if (compact) HomeFeatureCard("\u7f51\u7ad9\u64ad\u653e", Icons.Default.Language, Color(0xFF2878A8), Modifier.weight(1f).height(height), compact = true) {
                startActivity(Intent(this@MainActivity, NetworkHomeActivity::class.java))
            }
        } else {
            HomeFeatureCard("\u7f51\u7ad9\u64ad\u653e", Icons.Default.Language, Color(0xFF2878A8), Modifier.weight(1f).height(height), compact = compact) {
                startActivity(Intent(this@MainActivity, NetworkHomeActivity::class.java))
            }
            HomeFeatureCard("\u5f71\u89c6\u64ad\u653e", Icons.Default.Movie, Color(0xFFB46B2A), Modifier.weight(1f).height(height), compact = compact) {
                startActivity(Intent(this@MainActivity, MovieHomeActivity::class.java))
            }
        }
        if (compact && firstRow) HomeFeatureCard("\u5f71\u89c6\u64ad\u653e", Icons.Default.Movie, Color(0xFFB46B2A), Modifier.weight(1f).height(height), compact = true) {
            startActivity(Intent(this@MainActivity, MovieHomeActivity::class.java))
        }
    }

    private fun routeToMagnet(intent: Intent, finishAfterStart: Boolean): Boolean {
        val data = intent.data?.takeIf { it.scheme.equals("magnet", true) || it.scheme.equals("ed2k", true) }
        val debug = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        val debugSearch = debug && (intent.hasExtra("test-query") || intent.hasExtra("test-query-base64") || intent.hasExtra("test-engine"))
        val featureRoute = data != null || intent.hasExtra("open-tab") || debugSearch
        if (!featureRoute) return false
        val next = Intent(this@MainActivity, MagnetHomeActivity::class.java)
        data?.let { next.data = it }
        intent.extras?.let(next::putExtras)
        startActivity(next)
        if (finishAfterStart) finish()
        return true
    }
}

@Composable
private fun HomeFeatureCard(
    title: String,
    icon: ImageVector?,
    accent: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    symbol: String? = null,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Card(
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
        shape = shape,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.22f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp, pressedElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(if (compact) 12.dp else 16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 40.dp else 46.dp)
                    .background(accent.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (symbol != null) Text(symbol, fontSize = if (compact) 18.sp else 20.sp)
                else icon?.let { Icon(it, contentDescription = null, tint = accent, modifier = Modifier.size(if (compact) 22.dp else 24.dp)) }
            }
            Text(
                title,
                style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
