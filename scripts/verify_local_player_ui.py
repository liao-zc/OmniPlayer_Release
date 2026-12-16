"""Safe UI-only checks for local document playback and screen adaptation."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
ANDROID = "{http://schemas.android.com/apk/res/android}"


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


manifests = [
    "app/src/main/AndroidManifest.xml",
    "magnet/src/main/AndroidManifest.xml",
    "live/src/main/AndroidManifest.xml",
]
activities = []
for path in manifests:
    root = ET.fromstring(read(path))
    application = root.find("application")
    activities.extend((path, node) for node in application.findall("activity"))

main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
local = read("app/src/main/java/com/omniplayer/LocalMediaActivity.kt")
magnet_player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
live_player = read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
shared_controls = read("core/src/main/java/com/omniplayer/core/media/PlayerUi.kt")
checks = {
    "every app activity allows resize and has no fixed orientation": all(
        node.get(ANDROID + "resizeableActivity") == "true"
        and node.get(ANDROID + "screenOrientation") is None
        for _, node in activities
    ),
    "home keeps local-video browsing off the main page":
        "本地视频" not in main
        and 'localVideoPicker.launch(arrayOf("video/*"))' not in main,
    "local player reads selected document URI directly":
        "MediaItem.fromUri(uri)" in local
        and "PlayerView(context)" in local
        and "useController = false" in local
        and "PlayerControlsOverlay(" in local,
    "local player has seek, pause, speed and fullscreen controls":
        "AspectRatioFrameLayout.RESIZE_MODE_FIT" in local
        and "setPlaybackSpeed(speed)" in local
        and "onToggleFullscreen = { applyFullscreen(!fullscreen) }" in local
        and "PlaybackCommands.toggle(exo)" in local
        and "onSeekTo" in shared_controls
        and "Slider(" in shared_controls,
    "local player retains position across configuration recreation":
        'outState.putLong("position", savedPosition)' in local
        and 'savedInstanceState?.getLong("position")' in local
        and "override fun onConfigurationChanged" in local,
    "local player has no torrent or magnet task dependency": all(
        token not in local for token in ("TorrentTasks", "TorrentFileDataSource", "magnet:?")
    ),
    "magnet playback sizing reads current display orientation and dimensions":
        "LocalConfiguration.current" in magnet_player
        and "configuration.screenHeightDp" in magnet_player
        and "configuration.screenWidthDp" in magnet_player,
    "live playback layout reads current orientation":
        "LocalConfiguration.current" in live_player
        and "configuration.orientation" in live_player,
    "player overlay resource information uses readable text size":
        all('android:id="@+id/player_resource_info"' in read(path)
            and 'android:textSize="13sp"' in read(path)
            for path in ("magnet/src/main/res/layout/player_controls.xml",
                         "magnet/src/main/res/layout/player_overlay_controls.xml"))
        and "13f * DisplaySettings.scale(this@PlayerActivity)" in magnet_player,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
if not all(checks.values()):
    raise SystemExit("Safe local player UI checks failed")