package com.omniplayer

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.view.View
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Plays only user-selected document URIs. No network source or torrent task is created here. */
class LocalMediaActivity : ComponentActivity() {
    private var player: ExoPlayer? = null
    private var fullscreen by mutableStateOf(false)
    private var speed by mutableFloatStateOf(1f)
    private var savedPosition by mutableLongStateOf(0L)
    private var resumeAfterConfigurationChange = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: run { finish(); return }
        savedPosition = savedInstanceState?.getLong("position") ?: 0L
        speed = savedInstanceState?.getFloat("speed") ?: 1f
        resumeAfterConfigurationChange = savedInstanceState?.getBoolean("playWhenReady") ?: true
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
        exo.seekTo(savedPosition)
        exo.setPlaybackSpeed(speed)
        exo.playWhenReady = resumeAfterConfigurationChange

        setContent {
            val configuration = LocalConfiguration.current
            val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val displayName = remember(uri) { documentName(uri) }
            BackHandler(enabled = fullscreen) { applyFullscreen(false) }
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = Color.Black) {
                    Column(Modifier.fillMaxSize().background(Color.Black)) {
                        if (!fullscreen) Row(
                            Modifier.fillMaxWidth().background(Color(0xFF15191D)).padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { finish() }) { Icon(Icons.Default.ArrowBack, "返回", tint = Color.White) }
                            Text(displayName, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { applyFullscreen(!fullscreen) }) {
                                Icon(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    if (fullscreen) "退出全屏" else "全屏播放", tint = Color.White)
                            }
                        }

                        val videoHeight = if (landscape) {
                            minOf(configuration.screenHeightDp - 110, configuration.screenWidthDp * 9 / 16).coerceAtLeast(120).dp
                        } else (configuration.screenWidthDp * 9 / 16).coerceAtLeast(160).dp
                        Box(
                            if (fullscreen) Modifier.fillMaxWidth().weight(1f)
                            else Modifier.fillMaxWidth().height(videoHeight),
                            contentAlignment = Alignment.Center
                        ) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { context ->
                                    PlayerView(context).apply {
                                        player = exo
                                        useController = true
                                        controllerAutoShow = true
                                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                        contentDescription = "本地视频播放器，双击画面显示播放控制"
                                    }
                                },
                                update = { view -> if (view.player !== exo) view.player = exo }
                            )
                        }

                        if (fullscreen) Row(
                            Modifier.align(Alignment.End).background(Color(0x99000000)),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { applyFullscreen(false) }) {
                                Icon(Icons.Default.Close, "退出全屏", tint = Color.White)
                            }
                            Icon(Icons.Default.Speed, "播放倍速", tint = Color.White)
                            TextButton(onClick = { cycleSpeed(exo) }) { Text("${speed}×", color = Color.White) }
                        }

                        if (!fullscreen) Row(
                            Modifier.fillMaxWidth().background(Color(0xFF15191D)).padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End
                        ) {
                            Icon(Icons.Default.Speed, "播放倍速", tint = Color.White)
                            Spacer(Modifier.width(4.dp))
                            TextButton(onClick = { cycleSpeed(exo) }) {
                                Text("${speed}×", color = Color.White)
                            }
                        }

                        if (!fullscreen && !landscape) Spacer(Modifier.weight(1f))
                        if (!fullscreen && landscape) {
                            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)) {
                                Text("本地视频", color = Color.White, style = MaterialTheme.typography.titleMedium)
                                Text("文件由你从设备中选择并授权给 OmniPlayer。", color = Color(0xFFB8C0C8), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun documentName(uri: Uri): String {
        return runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: "本地视频"
    }

    private fun cycleSpeed(exo: ExoPlayer) {
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        speed = speeds[(speeds.indexOf(speed) + 1).mod(speeds.size)]
        exo.setPlaybackSpeed(speed)
    }

    private fun applyFullscreen(enabled: Boolean) {
        fullscreen = enabled
        requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            bars.hide(WindowInsetsCompat.Type.systemBars())
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else bars.show(WindowInsetsCompat.Type.systemBars())
        window.decorView.post { window.decorView.systemUiVisibility = if (enabled) View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY else 0 }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window.decorView.post { player?.let { savedPosition = it.currentPosition } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        player?.let {
            savedPosition = it.currentPosition
            resumeAfterConfigurationChange = it.playWhenReady
        }
        outState.putLong("position", savedPosition)
        outState.putFloat("speed", speed)
        outState.putBoolean("playWhenReady", resumeAfterConfigurationChange)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}
