package com.omniplayer.core.media

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlin.math.abs

/** 播放器浮层统一使用的进度快照。 */
data class PlaybackSnapshot(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val playing: Boolean = false,
)

fun formatPlaybackTime(value: Long): String {
    val seconds = (value.coerceAtLeast(0L) / 1000)
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%02d:%02d".format(seconds / 60, seconds % 60)
}

/** 周期读取播放进度，供控制条与浮层共用。 */
@Composable
fun rememberPlaybackSnapshot(player: Player, intervalMs: Long = 500L): PlaybackSnapshot {
    var snapshot by remember(player) {
        mutableStateOf(
            PlaybackSnapshot(
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = player.duration.takeIf { it > 0L } ?: 0L,
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
                playing = player.isPlaying,
            )
        )
    }
    LaunchedEffect(player) {
        while (true) {
            snapshot = PlaybackSnapshot(
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = player.duration.takeIf { it > 0L } ?: 0L,
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
                playing = player.isPlaying,
            )
            delay(intervalMs)
        }
    }
    return snapshot
}

/**
 * 统一的播放手势层：单击播放/暂停，横向滑动快进/快退，并显示操作反馈。
 * 磁力播放与网络播放共用同一套阈值与反馈样式。
 */
@Composable
fun PlayerGestureLayer(
    player: Player,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onInteraction: () -> Unit = {},
    onTogglePlay: (() -> Unit)? = null,
    onSeekTo: ((Long) -> Unit)? = null,
    onGesture: ((PlaybackGestureAction, Long) -> Unit)? = null,
    seekThreshold: Dp = 80.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val thresholdPx = with(density) { seekThreshold.toPx() }
    var dragging by remember { mutableStateOf(false) }
    var dragDelta by remember { mutableFloatStateOf(0f) }
    var feedback by remember { mutableStateOf<Pair<PlaybackGestureAction, Long>?>(null) }
    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(1_100L)
            feedback = null
        }
    }

    fun applySeek(deltaX: Float) {
        if (abs(deltaX) < thresholdPx) return
        val duration = player.duration.takeIf { it > 0L } ?: 0L
        val seek = FullscreenPlaybackPolicy.seekForSwipe(
            deltaX, 0f, thresholdPx, player.currentPosition.coerceAtLeast(0L), duration
        ) ?: return
        onSeekTo?.invoke(seek.targetMs) ?: PlaybackCommands.seekTo(player, seek.targetMs)
        feedback = seek.action to seek.targetMs
        onGesture?.invoke(seek.action, seek.targetMs)
    }

    Box(
        modifier = modifier
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onTap = {
                    val wasPlaying = player.playWhenReady
                    onInteraction()
                    onTogglePlay?.invoke() ?: PlaybackCommands.toggle(player)
                    val action = if (wasPlaying) PlaybackGestureAction.PAUSE else PlaybackGestureAction.PLAY
                    feedback = action to player.currentPosition.coerceAtLeast(0L)
                })
            }
            .pointerInput(enabled, thresholdPx) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = true
                        dragDelta = 0f
                        onInteraction()
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        dragDelta += amount
                    },
                    onDragEnd = {
                        dragging = false
                        applySeek(dragDelta)
                        dragDelta = 0f
                    },
                    onDragCancel = {
                        dragging = false
                        dragDelta = 0f
                    }
                )
            }
    ) {
        content()
        val shown = feedback
        if (shown != null) {
            val (action, position) = shown
            val label = when (action) {
                PlaybackGestureAction.REWIND -> "快退"
                PlaybackGestureAction.FORWARD -> "快进"
                PlaybackGestureAction.PAUSE -> "已暂停"
                PlaybackGestureAction.PLAY -> "继续播放"
                PlaybackGestureAction.NONE -> ""
            }
            val icon = when (action) {
                PlaybackGestureAction.REWIND -> Icons.Default.FastRewind
                PlaybackGestureAction.FORWARD -> Icons.Default.FastForward
                PlaybackGestureAction.PAUSE -> Icons.Default.Pause
                PlaybackGestureAction.PLAY -> Icons.Default.PlayArrow
                PlaybackGestureAction.NONE -> Icons.Default.PlayArrow
            }
            Surface(
                color = Color(0xD920252B),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp)
                ) {
                    Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(56.dp))
                    Text(
                        "$label ${formatPlaybackTime(position)}",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }
}

/**
 * 统一的播放控制条：顶部标题/返回/悬浮/全屏，中部播放操作，底部进度条。
 * 磁力与网络的专属按钮通过 [actionContent]、[controlsContent] 注入。
 */
@Composable
fun PlayerControlsOverlay(
    player: Player,
    title: String,
    visible: Boolean,
    fullscreen: Boolean,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onToggleFullscreen: (() -> Unit)? = null,
    onEnterFloating: (() -> Unit)? = null,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onPlayPause: (() -> Unit)? = null,
    onSeekBackward: (() -> Unit)? = null,
    onSeekForward: (() -> Unit)? = null,
    onSeekTo: ((Long) -> Unit)? = null,
    onUserInteraction: (() -> Unit)? = null,
    speed: Float = 1f,
    onSpeedSelected: ((Float) -> Unit)? = null,
    infoText: String = "",
    infoTextStyle: TextStyle = MaterialTheme.typography.labelSmall,
    actionContent: (@Composable RowScope.() -> Unit)? = null,
    controlsContent: (@Composable RowScope.() -> Unit)? = null,
    timelineOverlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    if (!visible) return
    val snapshot = rememberPlaybackSnapshot(player)
    var scrubbing by remember { mutableStateOf(false) }
    var preview by remember { mutableLongStateOf(0L) }
    var speedMenu by remember { mutableStateOf(false) }
    val position = if (scrubbing) preview else snapshot.positionMs
    val duration = snapshot.durationMs

    Box(modifier = modifier.fillMaxSize()) {
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color(0x99000000))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!fullscreen && onBack != null) {
                IconButton(onClick = onBack) {
                    onUserInteraction?.invoke()
                    Icon(Icons.Default.ArrowBack, "返回", tint = Color.White)
                }
            }
            Text(
                title,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
            actionContent?.invoke(this)
            Box {
                TextButton(onClick = { onUserInteraction?.invoke(); speedMenu = true }) {
                    Text("${"%.2f".format(speed)}×", color = Color.White)
                }
                DropdownMenu(speedMenu, onDismissRequest = { speedMenu = false }) {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { rate ->
                        DropdownMenuItem(
                            text = { Text("${rate}×") },
                            onClick = { onUserInteraction?.invoke(); onSpeedSelected?.invoke(rate); speedMenu = false }
                        )
                    }
                }
            }
            if (onEnterFloating != null) {
                IconButton(onClick = { onUserInteraction?.invoke(); onEnterFloating() }) {
                    Icon(Icons.Default.PictureInPictureAlt, "悬浮播放", tint = Color.White)
                }
            }
            if (onToggleFullscreen != null) {
                IconButton(onClick = { onUserInteraction?.invoke(); onToggleFullscreen() }) {
                    Icon(
                        if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                        if (fullscreen) "退出全屏" else "全屏播放",
                        tint = Color.White
                    )
                }
            }
        }

        Row(
            Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (onPrev != null) {
                IconButton(onClick = { onUserInteraction?.invoke(); onPrev() }) {
                    Icon(Icons.Default.SkipPrevious, "上一个", tint = Color.White, modifier = Modifier.size(30.dp))
                }
            }
            IconButton(onClick = { onUserInteraction?.invoke(); onSeekBackward?.invoke() ?: PlaybackCommands.seekBy(player, -FullscreenPlaybackPolicy.SEEK_STEP_MS) }) {
                Icon(Icons.Default.FastRewind, "快退", tint = Color.White, modifier = Modifier.size(34.dp))
            }
            IconButton(onClick = { onUserInteraction?.invoke(); onPlayPause?.invoke() ?: PlaybackCommands.toggle(player) }, modifier = Modifier.size(64.dp)) {
                Icon(
                    if (player.playWhenReady) Icons.Default.Pause else Icons.Default.PlayArrow,
                    "播放暂停",
                    tint = Color.White,
                    modifier = Modifier.size(52.dp)
                )
            }
            IconButton(onClick = { onUserInteraction?.invoke(); onSeekForward?.invoke() ?: PlaybackCommands.seekBy(player, FullscreenPlaybackPolicy.SEEK_STEP_MS) }) {
                Icon(Icons.Default.FastForward, "快进", tint = Color.White, modifier = Modifier.size(34.dp))
            }
            if (onNext != null) {
                IconButton(onClick = { onUserInteraction?.invoke(); onNext() }) {
                    Icon(Icons.Default.SkipNext, "下一个", tint = Color.White, modifier = Modifier.size(30.dp))
                }
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xB8000000))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            if (infoText.isNotBlank()) {
                Text(
                    infoText,
                    color = Color(0xFFE6E9ED),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = infoTextStyle,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatPlaybackTime(position), color = Color.White, style = MaterialTheme.typography.labelSmall)
                Box(Modifier.weight(1f).height(40.dp).padding(horizontal = 4.dp)) {
                    timelineOverlay?.invoke(this)
                    Slider(
                        value = if (duration > 0L) position.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                        onValueChange = {
                            if (!scrubbing) onUserInteraction?.invoke()
                            scrubbing = true
                            preview = it.toLong()
                        },
                        onValueChangeFinished = {
                            scrubbing = false
                            onSeekTo?.invoke(preview) ?: PlaybackCommands.seekTo(player, preview)
                            onUserInteraction?.invoke()
                        },
                        valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                        enabled = duration > 0L,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color(0xFF29CEC0),
                            inactiveTrackColor = Color(0x55FFFFFF)
                        ),
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Text(formatPlaybackTime(duration), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            if (controlsContent != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) { controlsContent() }
            }
        }
    }
}

/** 系统画中画（悬浮窗）能力封装，两个播放器共用。 */
object FloatingPlayback {
    fun isSupported(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun enter(activity: Activity, width: Int = 16, height: Int = 9): Boolean {
        if (!isSupported(activity)) return false
        return runCatching {
            activity.enterPictureInPictureMode(
                PictureInPictureParams.Builder().setAspectRatio(Rational(width, height)).build()
            )
        }.getOrDefault(false)
    }
}
