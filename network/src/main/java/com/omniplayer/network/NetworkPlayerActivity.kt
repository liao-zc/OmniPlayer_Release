package com.omniplayer.network

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** Plays an ordinary user-accessible video URL; protected-site extraction is intentionally not performed. */
class NetworkPlayerActivity : ComponentActivity() {
    private var exoPlayer: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (!url.startsWith("https://") && !url.startsWith("http://")) { finish(); return }
        val headers = buildMap {
            put("User-Agent", intent.getStringExtra(EXTRA_USER_AGENT).orEmpty().ifBlank { System.getProperty("http.agent").orEmpty() })
            intent.getStringExtra(EXTRA_COOKIE)?.takeIf(String::isNotBlank)?.let { put("Cookie", it) }
            intent.getStringExtra(EXTRA_REFERER)?.takeIf(String::isNotBlank)?.let { put("Referer", it) }
        }
        val httpFactory = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(headers)
        val player = ExoPlayer.Builder(this).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(httpFactory)).build()
        exoPlayer = player
        player.setMediaItem(MediaItem.fromUri(Uri.parse(url)))
        player.prepare()
        player.playWhenReady = true
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                val view = remember { PlayerView(this).apply { useController = true; controllerShowTimeoutMs = 3500; setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING); this.player = player } }
                AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
                DisposableEffect(Unit) { onDispose { view.player = null } }
            }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onPause() { exoPlayer?.pause(); super.onPause() }
    override fun onDestroy() { exoPlayer?.release(); exoPlayer = null; window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); super.onDestroy() }

    companion object {
        const val EXTRA_URL = "network-media-url"
        const val EXTRA_TITLE = "network-media-title"
        const val EXTRA_COOKIE = "network-media-cookie"
        const val EXTRA_USER_AGENT = "network-media-user-agent"
        const val EXTRA_REFERER = "network-media-referer"
    }
}
