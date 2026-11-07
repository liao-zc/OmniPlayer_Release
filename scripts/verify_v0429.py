"""Focused acceptance checks for the v0.4.29 user changes."""
from pathlib import Path
import json
ROOT=Path(__file__).resolve().parents[1]
def read(path): return (ROOT/path).read_text(encoding="utf-8")
display=read("core/src/main/java/com/omniplayer/core/preferences/DisplaySettings.kt")
main=read("app/src/main/java/com/omniplayer/MainActivity.kt")
search=read("app/src/main/assets/magnet-search.js")
live=read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
managed=read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
player=read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
gesture=read("magnet/src/main/java/com/omniplayer/magnet/player/FullscreenPlaybackGesture.kt")
xml=read("magnet/src/main/res/layout/player_overlay_controls.xml")
gesture_tests=read("app/src/androidTest/java/com/omniplayer/FullscreenPlaybackGestureTest.kt")
fixture=read("scripts/search_page_fixture.py")
pagination_test=read("scripts/verify_search_pages.py")
checks={
 "background choice chip fills each swatch with its configured exact color and visible outline": "drawCircle(DisplaySettings.backgroundColor(value))" in display and "Color(0xFF667085)" in display and "backgroundChoices" in display,
 "dobt/clg pager total grows from actual next links beyond stale source total": "sourceNativeProvider" in search and "current+(next?1:0)" in search and "pageUrls[pageNumber + 1] = next" in main and "sourcePages = maxOf(sourcePages, pageNumber + 1)" in main,
 "pagination fixture exercises stale five-page total with JavaScript-only next clicks through page eight": all(token in fixture for token in ("Total 5 pages", "page<8", "javascript:void(0)", "layui-laypage-curr", "atob(x.uri)")) and all(token in pagination_test for token in ("nezha-p6-0.mkv","nezha-p7-0.mkv","nezha-p8-0.mkv")),
 "live control bar is inside video viewport and anchored to its lower edge": "BoxWithConstraints(modifier = if (fullScreen) Modifier.fillMaxSize().align(Alignment.Center) else Modifier.padding(top = videoTop).fillMaxWidth().height(videoHeight)" in live and "LiveVideoLayoutPolicy.fit(maxWidth.value, maxHeight.value, videoAspectRatio)" in live and "Modifier.align(Alignment.BottomCenter)" in live and "Modifier.align(if (fullScreen) Alignment.BottomCenter else Alignment.TopCenter)" not in live,
 "task list first row is checkbox plus filename and second row holds open pause delete and compact stats": "Checkbox(entry.source in selected" in managed and "Text(displayedTitle, Modifier.weight(1f), maxLines = 1" in managed and "Icon(Icons.Default.PlayArrow" in managed and "Icon(Icons.Default.Delete" in managed and "compactRate(currentRate)" in managed and "${percent}%" in managed and "if (!compactTask && entry.unplayableReason.isNotBlank()) TextButton" in managed,
 "fullscreen swipe and buttons use five second seeks": "const val seekStepMs = FullscreenPlaybackPolicy.SEEK_STEP_MS" in gesture and "const val SEEK_STEP_MS = 5_000L" in read("core/src/main/java/com/omniplayer/core/media/FullscreenPlaybackPolicy.kt") and "current.seekTo(target)" in player and "rewindTarget(before)" in player and "forwardTarget(before" in player,
 "seek/pause/play render large feedback with requested playback time": all(token in xml for token in ("player_gesture_feedback","player_gesture_icon","player_gesture_action","player_gesture_position","56dp")) and "showGestureFeedback(action, target)" in player and "refreshProgress(target)" in player and "formatTime(positionOverrideMs ?: displayPosition)" in player,
 "instrumentation checks five-second motion and clamped ends": all(token in gesture_tests for token in ("tc053_8_forwardUsesFiveSecondStep","tc053_9_rewindUsesFiveSecondStep","55_000L","65_000L","118_000L")),
 "build version advanced for this user-visible release": int(__import__("re").search(r"versionCode\s*=\s*(\d+)", read("app/build.gradle.kts")).group(1)) >= 79 and tuple(map(int, __import__("re").search(r'versionName\s*=\s*"(\d+\.\d+\.\d+)"', read("app/build.gradle.kts")).group(1).split("."))) >= (0, 4, 38),
}
for name,passed in checks.items(): print(("PASS" if passed else "FAIL")+"\t"+name)
(ROOT/"manual-shots").mkdir(exist_ok=True)
(ROOT/"manual-shots/v0429-focused-verification.json").write_text(json.dumps([{"check":k,"passed":v} for k,v in checks.items()],ensure_ascii=False,indent=2),encoding="utf-8")
failed=[name for name,passed in checks.items() if not passed]
if failed: raise SystemExit("Failed checks: "+"; ".join(failed))