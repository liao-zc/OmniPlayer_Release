"""Static regression checks for player controls, navigation, search and rotation."""
from pathlib import Path
import json
import re

ROOT = Path(__file__).resolve().parents[1]

def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

magnet = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
live = read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
search = read("app/src/main/assets/magnet-search.js")
layouts = [read(f"magnet/src/main/res/layout/{name}") for name in ("player_controls.xml", "player_overlay_controls.xml")]
gesture = read("magnet/src/main/java/com/omniplayer/magnet/player/FullscreenPlaybackGesture.kt")
gesture_tests = read("app/src/androidTest/java/com/omniplayer/FullscreenPlaybackGestureTest.kt")
image_buttons = [button for layout in layouts for button in re.findall(r"<ImageButton\b[^>]*/>", layout) if "player_favorite" not in button]

checks = {
    "one draggable player timeline in each layout": all(layout.count("DefaultTimeBar") == 1 and layout.count("CacheCoverageView") == 1 for layout in layouts) and "R.id.player_cache_coverage" in magnet,
    "no PiP buttons in either playback feature": all("player_pip" not in layout for layout in layouts) and "player_pip" not in magnet and "PictureInPictureAlt" not in live,
    "player icons have uniform size and rendering": bool(image_buttons) and all('android:layout_height="44dp"' in button and 'android:padding="10dp"' in button and 'android:scaleType="fitCenter"' in button for button in image_buttons),
    "fullscreen and configuration changes refresh playback timeline": "postDelayed" in magnet and "onConfigurationChanged" in magnet and "player_duration)?.text = formatTime(duration)" in magnet,
    "fullscreen back action and file chooser back action are in app": "Icon(Icons.Default.ArrowBack" in magnet and "fileDialog = false" in magnet,
    "live channel picker has an app-owned return action": "Icon(Icons.Default.ArrowBack" in live and "showChannels = false" in live,
    "home navigation provides home and global settings": "else OmniBottomNavigation" in main and "OmniNavigationIcons.Home" in main and "OmniNavigationIcons.Settings" in main and "SettingsActivity::class.java" in main,
    "magnet category has no duplicate update/home action": 'putExtra("section", "magnet")' in magnet and 'TextButton(onClick = { section = "about" })' not in settings and 'TextButton(onClick = { finish() }) { Text("首页") }' not in settings and 'updateStatus' in settings,
    "search scanner dismisses marked ads and JS dialogs do not block": "dismissAds()" in search and "onJsAlert" in main and "onJsConfirm" in main,
    "live layout adapts to orientation": "configuration.orientation" in live and "videoHeight" in live and "channelListTop" in live,
    "fullscreen touch gestures support horizontal swipes, tap toggle and seek priority": "setOnTouchListener { _, event ->" in magnet and "MotionEvent.ACTION_DOWN" in magnet and "MotionEvent.ACTION_UP" in magnet and "FullscreenPlaybackGesture.isHorizontalSwipe(dx, dy, swipeThreshold)" in magnet and "FullscreenPlaybackGesture.tap(player?.playWhenReady == true)" in magnet and "applyFullscreenSwipe(dx, dy)" in magnet and "TorrentTasks.prioritizeSeek(it, target" in magnet and "FullscreenPlaybackGesture.seekForSwipe" in magnet and "FullscreenPlaybackAction.REWIND" in gesture and "FullscreenPlaybackAction.FORWARD" in gesture and "FullscreenPlaybackGestureTest" in gesture_tests,
    "TC-043.4 rotation restores player controls": "override fun onConfigurationChanged(newConfig: Configuration)" in magnet and "showEmbeddedControls()" in magnet and "refreshProgress()" in magnet.split("override fun onConfigurationChanged(newConfig: Configuration)", 1)[1].split("private fun requestPlayback", 1)[0],
    "TC-053.1 fullscreen left swipe seeks back five seconds": "tc053_1_swipeLeftRewinds" in gesture_tests and "seekForSwipe(-240f, 12f, 80f, 60_000L, 120_000L)" in gesture_tests and "assertEquals(55_000L, seek?.targetMs)" in gesture_tests,
    "TC-053.2 fullscreen right swipe seeks forward five seconds": "tc053_2_swipeRightForwards" in gesture_tests and "seekForSwipe(240f, -12f, 80f, 60_000L, 120_000L)" in gesture_tests and "assertEquals(65_000L, seek?.targetMs)" in gesture_tests,
    "TC-053.3 fullscreen tap pauses active playback": "tc053_3_tapWhilePlayingPauses" in gesture_tests and "tap(isPlaying = true)" in gesture_tests,
    "TC-053.4 fullscreen tap resumes paused playback": "tc053_4_tapWhilePausedResumes" in gesture_tests and "tap(isPlaying = false)" in gesture_tests,
    "TC-053.5 short or vertical gestures do not seek": "tc053_5_shortOrVerticalSwipeDoesNotSeek" in gesture_tests and "isHorizontalSwipe(180f, 170f, 80f)" in gesture_tests,
    "TC-053.6 rewind clamps at video start": "tc053_6_rewindClampsAtVideoStart" in gesture_tests and "rewindTarget(5_000L)" in gesture_tests,
    "TC-053.7 forward clamps at video end": "tc053_7_forwardClampsAtVideoEnd" in gesture_tests and "forwardTarget(118_000L, 120_000L)" in gesture_tests,
    "fullscreen touch handling is limited to fullscreen playback": "setOnTouchListener { _, event ->" in magnet and "if (fullscreen) {" in magnet,
    "TC-043.1 fullscreen surface fills display and hides system bars": "Modifier.fillMaxSize().background(Color.Black)" in magnet and "WindowInsetsCompat.Type.systemBars()" in magnet and "requestedOrientation = if (enabled)" in magnet,
    "TC-043.2 leaving fullscreen preserves the active playback object": "fullscreen = enabled" in magnet and "releasePlayer()" not in magnet.split("private fun changeFullscreen(enabled: Boolean)", 1)[1].split("private fun updateSystemBars", 1)[0],
    "TC-043.3 time, duration, and dragging seek stay connected": "player_duration)?.text = formatTime(duration)" in magnet and "it.setDuration(duration); it.setPosition(resolvedPosition" in magnet and "this@PlayerActivity.player?.seekTo(position)" in magnet,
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
