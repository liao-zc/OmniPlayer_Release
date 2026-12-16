"""Static regression checks for player controls, navigation, search and rotation."""
from pathlib import Path
import json
import re

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

magnet = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
live = read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
network = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
local = read("app/src/main/java/com/omniplayer/LocalMediaActivity.kt")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
search = read("app/src/main/assets/magnet-search.js")
layouts = [read(f"magnet/src/main/res/layout/{name}") for name in ("player_controls.xml", "player_overlay_controls.xml")]
gesture = read("core/src/main/java/com/omniplayer/core/media/FullscreenPlaybackPolicy.kt")
player_ui = read("core/src/main/java/com/omniplayer/core/media/PlayerUi.kt")
gesture_tests = read("app/src/androidTest/java/com/omniplayer/FullscreenPlaybackGestureTest.kt")
image_buttons = [button for layout in layouts for button in re.findall(r"<ImageButton\b[^>]*/>", layout) if "player_favorite" not in button]

checks = {
    "one draggable player timeline shared by both features": player_ui.count("Slider(") == 1 and "if (onSeekTo != null) onSeekTo(preview)" in player_ui and "timelineOverlay?.invoke(this)" in player_ui and "CacheCoverageView(context)" in magnet,
    "no PiP buttons in either playback feature": all("player_pip" not in layout for layout in layouts) and "player_pip" not in magnet and "PictureInPictureAlt" not in live,
    "player icons have uniform size and rendering": bool(image_buttons) and all('android:layout_height="44dp"' in button and 'android:padding="10dp"' in button and 'android:scaleType="fitCenter"' in button for button in image_buttons),
    "shared playback toolbar follows the requested action order": all(
        player_ui.split("fun PlayerControlsOverlay(", 1)[1].index(token) < player_ui.split("fun PlayerControlsOverlay(", 1)[1].index(next_token)
        for token, next_token in zip(
            ("if (onPrev != null)", "Icons.Default.FastRewind", "if (onPlayPause != null) onPlayPause()", "Icons.Default.FastForward", "if (onNext != null)", "actionContent?.invoke(this)", "speedMenu = true", "controlsContent?.invoke(this)", "if (onToggleFullscreen != null)"),
            ("Icons.Default.FastRewind", "if (onPlayPause != null) onPlayPause()", "Icons.Default.FastForward", "if (onNext != null)", "actionContent?.invoke(this)", "speedMenu = true", "controlsContent?.invoke(this)", "if (onToggleFullscreen != null)", "object FloatingPlayback"),
        )
    ) and "Icons.Default.HighQuality" in magnet and "showTrackMenu()" in magnet and "Icons.Default.PlaylistPlay" in magnet,
    "all in-app video players put their common controls below the video image":
        "height(videoHeight + 92.dp)" in local and "PlayerControlsOverlay(" in local
        and "PlayerControlsOverlay(" in magnet and "val playbackSurfaceHeight = inlineVideoHeight + PlayerControlsLayoutPolicy.embeddedHeight()" in magnet
        and "PlayerControlsOverlay(" in network and "coerceAtLeast(190f).dp + 92.dp" in network
        and "val channelListTop = videoTop + videoHeight + videoControlsHeight + 8.dp" in live and "Row(Modifier.align(Alignment.BottomCenter)" in live,
    "embedded player controls reserve stable height and fixed-size touch targets": "fun embeddedHeight(): Dp = 128.dp" in player_ui and "CONTROL_ACTION_HEIGHT_DP = 48" in player_ui and "CONTROL_ICON_SIZE_DP = 24" in player_ui and "PlayerControlsLayoutPolicy.embeddedHeight()" in magnet,
    "buffering and ready states expose the same player action row": magnet.count("actionContent = playerActions") == 2 and "val playerActions:" in magnet and "val taskControls:" in magnet,
    "playback timeline separates loaded content from the playhead": "activeTrackColor = Color.Transparent" in player_ui and "drawRoundRect(Color(0xFF55595E)" in player_ui and "drawRoundRect(Color(0xFFF1F3F5)" in player_ui and "snapshot.bufferedMs" in player_ui and "timelineOverlay?.invoke(this)" in player_ui and "thumbColor = Color(0xFF29CEC0)" in player_ui and "resources.displayMetrics.density * 4f" in read("magnet/src/main/java/com/omniplayer/magnet/player/CacheCoverageView.kt"),
    "download status keeps its compact card and shows connected peers only while active": "Surface(" in player_ui and "showConnectedPeers(" in magnet and "transferInProgress) add(" in magnet and "currentTask.peers" in magnet and "!complete && !cancelled" in player_ui,
    "fullscreen and configuration changes preserve player controls": "onConfigurationChanged" in magnet and "showEmbeddedControls()" in magnet.split("override fun onConfigurationChanged", 1)[1].split("private fun requestPlayback", 1)[0] and "formatPlaybackTime(duration)" in player_ui,
    "magnet fullscreen keeps a stable TextureView and updates LibVLC window geometry": "PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS" in magnet and "shouldAutoHideFullscreen(fullscreen, floating)" in magnet and "onConfigurationChanged" in magnet and 'app:surface_type="texture_view"' in read("magnet/src/main/res/layout/player_surface.xml") and "observeVideoOutputSize(videoOutput)" in read("magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt") and "refreshFullscreenVideoOutput" not in magnet,
    "magnet keeps one root-mounted video surface and scroll-tracks its inline placeholder": "Box(Modifier.fillMaxSize()) {\n                if (fullscreen || floating)" in magnet and "positionInRoot()" in magnet and "inlineVideoSize = coordinates.size" in magnet and "movableContentOf" not in magnet and magnet.rfind("VideoSurface(\n                    modifier = if") > magnet.index("if (fullscreen || floating)"),
    "magnet controls use the full video width and fit one row": "stableControlCellWidth" not in magnet and "stableControlCellWidth" not in player_ui and "Modifier.horizontalScroll" not in player_ui and "Modifier.fillMaxWidth(),\n                verticalAlignment = Alignment.CenterVertically" in player_ui and magnet.count("Modifier.weight(1f)") >= 4 and "CONTROL_ACTION_HEIGHT_DP = 48" in player_ui and "CONTROL_ICON_SIZE_DP = 24" in player_ui,
    "torrent file list shows ten 50dp rows by default": "FILE_LIST_DEFAULT_VISIBLE_ITEMS = 10" in magnet and "FILE_LIST_ROW_MIN_HEIGHT = 50.dp" in magnet and "FILE_LIST_MAX_HEIGHT = (FILE_LIST_ROW_MIN_HEIGHT.value * FILE_LIST_DEFAULT_VISIBLE_ITEMS).dp" in magnet and "heightIn(max = FILE_LIST_MAX_HEIGHT)" in magnet,
    "fullscreen back action and file chooser back action are in app": "Icon(Icons.Default.ArrowBack" in magnet and "fileDialog = false" in magnet,
    "live channel picker has an app-owned return action": "Icon(Icons.Default.ArrowBack" in live and "showChannels = false" in live,
    "home navigation provides home and global settings": "else OmniBottomNavigation" in main and "OmniNavigationIcons.Home" in main and "OmniNavigationIcons.Settings" in main and "SettingsActivity::class.java" in main,
    "magnet category has no duplicate update/home action": 'putExtra("section", "magnet")' in magnet and 'TextButton(onClick = { section = "about" })' not in settings and 'TextButton(onClick = { finish() }) { Text("棣栭〉") }' not in settings and 'updateStatus' in settings,
    "search scanner dismisses marked ads and JS dialogs do not block": "dismissAds()" in search and "onJsAlert" in main and "onJsConfirm" in main,
    "live layout adapts to orientation": "configuration.orientation" in live and "videoHeight" in live and "channelListTop" in live,
    "fullscreen touch gestures use the shared core layer and prioritize seek operations": "PlayerGestureLayer(" in magnet and "enabled = fullscreen" in magnet and "awaitEachGesture" in player_ui and "pointerInput(enabled, thresholdPx" in player_ui and "FullscreenPlaybackPolicy.seekForSwipe" in player_ui and "fun rewindTarget" in gesture and "fun forwardTarget" in gesture and "TorrentTasks.prioritizeSeek" in magnet and "FullscreenPlaybackGestureTest" in gesture_tests,
    "TC-043.4 rotation restores player controls": "override fun onConfigurationChanged(newConfig: Configuration)" in magnet and "showEmbeddedControls()" in magnet.split("override fun onConfigurationChanged(newConfig: Configuration)", 1)[1].split("private fun requestPlayback", 1)[0],
    "TC-053.1 fullscreen left swipe seeks back five seconds": "tc053_1_swipeLeftRewinds" in gesture_tests and "seekForSwipe(-240f, 12f, 80f, 60_000L, 120_000L)" in gesture_tests and "assertEquals(55_000L, seek?.targetMs)" in gesture_tests,
    "TC-053.2 fullscreen right swipe seeks forward five seconds": "tc053_2_swipeRightForwards" in gesture_tests and "seekForSwipe(240f, -12f, 80f, 60_000L, 120_000L)" in gesture_tests and "assertEquals(65_000L, seek?.targetMs)" in gesture_tests,
    "TC-053.3 fullscreen tap pauses active playback": "tc053_3_tapWhilePlayingPauses" in gesture_tests and "tap(isPlaying = true)" in gesture_tests,
    "TC-053.4 fullscreen tap resumes paused playback": "tc053_4_tapWhilePausedResumes" in gesture_tests and "tap(isPlaying = false)" in gesture_tests,
    "TC-053.5 short or vertical gestures do not seek": "tc053_5_shortOrVerticalSwipeDoesNotSeek" in gesture_tests and "isHorizontalSwipe(180f, 170f, 80f)" in gesture_tests,
    "TC-053.6 rewind clamps at video start": "tc053_6_rewindClampsAtVideoStart" in gesture_tests and "rewindTarget(5_000L)" in gesture_tests,
    "TC-053.7 forward clamps at video end": "tc053_7_forwardClampsAtVideoEnd" in gesture_tests and "forwardTarget(118_000L, 120_000L)" in gesture_tests,
    "fullscreen touch handling is limited to fullscreen playback": "PlayerGestureLayer(" in magnet and "enabled = fullscreen" in magnet,
    "TC-043.1 fullscreen surface fills display and hides system bars": "Modifier.fillMaxSize().background(Color.Black)" in magnet and "WindowInsetsCompat.Type.systemBars()" in magnet and "requestedOrientation = if (enabled)" in magnet,
    "TC-043.2 leaving fullscreen preserves the active playback object": "fullscreen = enabled" in magnet and "releasePlayer()" not in magnet.split("private fun changeFullscreen(enabled: Boolean)", 1)[1].split("private fun updateSystemBars", 1)[0],
    "TC-043.3 time, duration, and dragging seek stay connected": "formatPlaybackTime(position)" in player_ui and "formatPlaybackTime(duration)" in player_ui and "if (onSeekTo != null) onSeekTo(preview)" in player_ui and "Slider(" in player_ui,
    "magnet inline preview shrinks in landscape": "inlineVideoHeight" in magnet and "Configuration.ORIENTATION_LANDSCAPE" in magnet,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)

out = ROOT / "manual-shots" / "player-ui-verification.json"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(json.dumps([{"check": name, "passed": passed} for name, passed in checks.items()], ensure_ascii=False, indent=2), encoding="utf-8")
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
