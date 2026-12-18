package com.omniplayer.core.media

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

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

/** Reserves enough vertical space for playback details, the timeline, and one control row. */
object PlayerControlsLayoutPolicy {
    const val CONTROL_ACTION_HEIGHT_DP = 48
    const val CONTROL_ICON_SIZE_DP = 24

    fun embeddedHeight(): Dp = 128.dp

    fun showConnectedPeers(download: Boolean, paused: Boolean, queued: Boolean, complete: Boolean, cancelled: Boolean): Boolean =
        download && !paused && !queued && !complete && !cancelled
}

/** 周期读取播放进度，供控制条与浮层共用。 */
@Composable
fun rememberPlaybackSnapshot(player: Player?, intervalMs: Long = 500L): PlaybackSnapshot {
    var snapshot by remember(player) {
        mutableStateOf(
            player?.let {
                PlaybackSnapshot(
                    positionMs = it.currentPosition.coerceAtLeast(0L),
                    durationMs = it.duration.takeIf { duration -> duration > 0L } ?: 0L,
                    bufferedMs = it.bufferedPosition.coerceAtLeast(0L),
                    playing = it.isPlaying,
                )
            } ?: PlaybackSnapshot()
        )
    }
    LaunchedEffect(player) {
        while (player != null) {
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
 * 统一的播放手势层：单击播放/暂停，横向滑动快进/快退，纵向滑动调节音量，并显示操作反馈。
 * 磁力播放与网络播放共用同一套阈值与反馈样式。
 */
@Composable
fun PlayerGestureLayer(
    player: Player,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onInteraction: () -> Unit = {},
    onTogglePlay: (() -> Unit)? = null,
    onTap: (() -> Unit)? = null,
    onSeekTo: ((Long) -> Unit)? = null,
    onGesture: ((PlaybackGestureAction, Long) -> Unit)? = null,
    /** 传入后启用全屏纵向音量手势：上滑增大、下滑减小，参数为 0..1 的目标音量。 */
    onVolumeChange: ((Float) -> Unit)? = null,
    /** 手势开始时读取当前音量，避免使用过期状态。 */
    volumeProvider: (() -> Float)? = null,
    seekThreshold: Dp = 80.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val thresholdPx = with(density) { seekThreshold.toPx() }
    val volumeRangePx = with(density) { 300.dp.toPx() }
    var feedback by remember { mutableStateOf<Pair<PlaybackGestureAction, Long>?>(null) }
    var volumeLevel by remember { mutableStateOf<Float?>(null) }
    var volumeActive by remember { mutableStateOf(false) }
    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(1_100L)
            feedback = null
        }
    }
    LaunchedEffect(volumeActive, volumeLevel) {
        if (!volumeActive && volumeLevel != null) {
            delay(1_000L)
            volumeLevel = null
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
            .pointerInput(enabled, thresholdPx, volumeRangePx, onVolumeChange != null) {
                if (!enabled) return@pointerInput
                val controlsHeight = with(density) { 150.dp.toPx() }
                awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        // Leave the bottom control strip to its own controls. Consuming
                        // pointer events here prevents the timeline slider from receiving
                        // horizontal drags, so users can only tap to seek.
                        if (down.position.y >= size.height - controlsHeight) {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                            return@awaitEachGesture
                        }
                        var previous = down.position
                        var distance = Offset.Zero
                        var axis = 0
                        var startVolume = 1f
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUpIgnoreConsumed()) {
                                when (axis) {
                                    0 -> if (down.position.y < size.height - controlsHeight) {
                                        onInteraction()
                                        if (onTap != null) onTap()
                                        else {
                                            val wasPlaying = player.playWhenReady
                                            onTogglePlay?.invoke() ?: PlaybackCommands.toggle(player)
                                            val action = if (wasPlaying) PlaybackGestureAction.PAUSE else PlaybackGestureAction.PLAY
                                            feedback = action to player.currentPosition.coerceAtLeast(0L)
                                        }
                                    }
                                    1 -> applySeek(distance.x)
                                    2 -> volumeActive = false
                                }
                                break
                            }
                            distance += change.position - previous
                            previous = change.position
                            if (axis == 0 && distance.getDistance() > viewConfiguration.touchSlop) {
                                axis = when {
                                    abs(distance.x) >= abs(distance.y) -> 1
                                    onVolumeChange != null -> 2
                                    else -> 3
                                }
                                if (axis == 1 || axis == 2) onInteraction()
                                if (axis == 2) {
                                    startVolume = (volumeProvider?.invoke() ?: 1f).coerceIn(0f, 1f)
                                    volumeActive = true
                                    volumeLevel = startVolume
                                }
                            }
                            if (axis != 0) change.consume()
                            if (axis == 2) {
                                val target = (startVolume - distance.y / volumeRangePx).coerceIn(0f, 1f)
                                onVolumeChange?.invoke(target)
                                volumeLevel = target
                            }
                        }
                }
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
        // 纵向音量条紧贴画面右侧，宽度很小，尽量不遮挡视频内容。
        volumeLevel?.let { level ->
            val fraction = level.coerceIn(0f, 1f)
            Column(
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp)
                    .semantics { contentDescription = "音量 ${(fraction * 100).roundToInt()}%" },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("${(fraction * 100).roundToInt()}", color = Color.White,
                    style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier.width(10.dp).height(180.dp)
                        .background(Color(0x8020252B), RoundedCornerShape(5.dp))
                        .padding(2.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        Modifier.width(6.dp).fillMaxHeight(fraction)
                            .background(Color(0xF2FFFFFF), RoundedCornerShape(3.dp))
                    )
                }
            }
        }
    }
}

/** Compact, accessible action cell used to keep every player control on one row. */
@Composable
fun PlayerControlButton(
    onClick: () -> Unit,
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
    Box(
        modifier = modifier
            .height(PlayerControlsLayoutPolicy.CONTROL_ACTION_HEIGHT_DP.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint,
            modifier = Modifier.size(PlayerControlsLayoutPolicy.CONTROL_ICON_SIZE_DP.dp))
    }
}

/** Shared playback controls, ordered as episode navigation, seeking, playback, feature actions, speed and fullscreen. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun PlayerControlsOverlay(
    player: Player?,
    title: String,
    visible: Boolean,
    fullscreen: Boolean,
    modifier: Modifier = Modifier,
    positionHintMs: Long = 0L,
    durationHintMs: Long = 0L,
    onBack: (() -> Unit)? = null,
    onToggleFullscreen: (() -> Unit)? = null,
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
    showBufferedProgress: Boolean = true,
    actionContent: (@Composable RowScope.() -> Unit)? = null,
    controlsContent: (@Composable RowScope.() -> Unit)? = null,
    timelineOverlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    if (!visible) return
    val snapshot = rememberPlaybackSnapshot(player)
    var scrubbing by remember { mutableStateOf(false) }
    var preview by remember { mutableLongStateOf(0L) }
    var speedMenu by remember { mutableStateOf(false) }
    val position = if (scrubbing) preview else snapshot.positionMs.takeIf { player != null || it > 0L } ?: positionHintMs.coerceAtLeast(0L)
    val duration = snapshot.durationMs.takeIf { it > 0L } ?: durationHintMs.coerceAtLeast(0L)
    Box(modifier.fillMaxSize()) {
        if (onBack != null || title.isNotBlank()) androidx.compose.foundation.layout.Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) androidx.compose.material3.IconButton(onClick = { onUserInteraction?.invoke(); onBack() }) {
                Icon(Icons.Default.ArrowBack, "返回", tint = Color.White)
            }
            Text(title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xB8000000)).padding(horizontal = 6.dp, vertical = 3.dp)) {
            if (infoText.isNotBlank()) Surface(
                color = Color(0x66333B44), shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp)
            ) {
                Text(infoText, color = Color(0xFFF1F3F5), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, style = infoTextStyle,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
            }
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatPlaybackTime(position), color = Color.White, style = MaterialTheme.typography.labelSmall)
                Box(Modifier.weight(1f).height(30.dp).padding(horizontal = 4.dp)) {
                    Slider(value = if (duration > 0L) position.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                        onValueChange = { if (!scrubbing) onUserInteraction?.invoke(); scrubbing = true; preview = it.toLong() },
                        onValueChangeFinished = {
                            scrubbing = false
                            if (onSeekTo != null) onSeekTo(preview) else player?.let { PlaybackCommands.seekTo(it, preview) }
                            onUserInteraction?.invoke()
                        },
                        valueRange = 0f..duration.coerceAtLeast(1L).toFloat(), enabled = duration > 0L,
                        colors = SliderDefaults.colors(thumbColor = Color(0xFF29CEC0), activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
                        thumb = { Box(Modifier.size(10.dp).background(Color(0xFF29CEC0), CircleShape)) },
                        track = {
                            Box(Modifier.fillMaxWidth().height(4.dp)) {
                                Canvas(Modifier.fillMaxSize()) {
                                    val trackRadius = CornerRadius(size.height / 2f)
                                    drawRoundRect(Color(0xFF55595E), cornerRadius = trackRadius)
                                    if (showBufferedProgress && duration > 0L && snapshot.bufferedMs > 0L) {
                                        val bufferedWidth = size.width * (snapshot.bufferedMs.toFloat() / duration).coerceIn(0f, 1f)
                                        drawRoundRect(Color(0xFFF1F3F5), topLeft = Offset.Zero,
                                            size = Size(bufferedWidth, size.height), cornerRadius = trackRadius)
                                    }
                                }
                                timelineOverlay?.invoke(this)
                            }
                        },
                        modifier = Modifier.fillMaxSize())
                }
                Text(formatPlaybackTime(duration), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val actionModifier = Modifier.weight(1f)
                if (onPrev != null) PlayerControlButton({ onUserInteraction?.invoke(); onPrev() }, Icons.Default.SkipPrevious, "上一集", actionModifier)
                PlayerControlButton({ onUserInteraction?.invoke(); if (onSeekBackward != null) onSeekBackward() else player?.let { PlaybackCommands.seekBy(it, -FullscreenPlaybackPolicy.SEEK_STEP_MS) } }, Icons.Default.FastRewind, "快退", actionModifier)
                PlayerControlButton({ onUserInteraction?.invoke(); if (onPlayPause != null) onPlayPause() else player?.let(PlaybackCommands::toggle) }, if (player?.playWhenReady == true) Icons.Default.Pause else Icons.Default.PlayArrow, "暂停/继续", actionModifier)
                PlayerControlButton({ onUserInteraction?.invoke(); if (onSeekForward != null) onSeekForward() else player?.let { PlaybackCommands.seekBy(it, FullscreenPlaybackPolicy.SEEK_STEP_MS) } }, Icons.Default.FastForward, "快进", actionModifier)
                if (onNext != null) PlayerControlButton({ onUserInteraction?.invoke(); onNext() }, Icons.Default.SkipNext, "下一集", actionModifier)
                actionContent?.invoke(this)
                BoxWithConstraints(
                    Modifier.weight(1f)
                        .height(PlayerControlsLayoutPolicy.CONTROL_ACTION_HEIGHT_DP.dp)
                        .clickable(role = Role.Button) {
                            onUserInteraction?.invoke()
                            speedMenu = true
                        }
                        .semantics { contentDescription = "倍速 ${"%.2f".format(speed)}×" },
                    contentAlignment = Alignment.Center
                ) {
                    val compact = maxWidth < 40.dp
                    if (compact) {
                        Text("${speed}×", color = Color.White, style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, softWrap = false)
                    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Text("${speed}×", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(speedMenu, onDismissRequest = { speedMenu = false }) {
                        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 5f, 10f).forEach { rate ->
                            DropdownMenuItem(
                                text = { Text("${rate}×") },
                                onClick = {
                                    onUserInteraction?.invoke()
                                    onSpeedSelected?.invoke(rate)
                                    speedMenu = false
                                }
                            )
                        }
                    }
                }
                controlsContent?.invoke(this)
                if (onToggleFullscreen != null) PlayerControlButton({ onUserInteraction?.invoke(); onToggleFullscreen() }, if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, if (fullscreen) "退出全屏" else "全屏", actionModifier)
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
