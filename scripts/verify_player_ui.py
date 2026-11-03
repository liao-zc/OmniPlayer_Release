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
image_buttons = [button for layout in layouts for button in re.findall(r"<ImageButton\b[^>]*/>", layout) if "player_favorite" not in button]

checks = {
    "one draggable player timeline in each layout": all(layout.count("DefaultTimeBar") == 1 and layout.count("CacheCoverageView") == 1 for layout in layouts) and "R.id.player_cache_coverage" in magnet,
    "no PiP buttons in either playback feature": all("player_pip" not in layout for layout in layouts) and "player_pip" not in magnet and "PictureInPictureAlt" not in live,
    "player icons have uniform size and rendering": bool(image_buttons) and all('android:layout_height="44dp"' in button and 'android:padding="10dp"' in button and 'android:scaleType="fitCenter"' in button for button in image_buttons),
    "fullscreen and configuration changes refresh playback timeline": "postDelayed" in magnet and "onConfigurationChanged" in magnet and "player_duration)?.text = formatTime(duration)" in magnet,
    "fullscreen back action and file chooser back action are in app": "Icon(Icons.Default.ArrowBack" in magnet and "fileDialog = false" in magnet,
    "live channel picker has an app-owned return action": "Icon(Icons.Default.ArrowBack" in live and "showChannels = false" in live,
    "home navigation provides home and global settings": "else NavigationBar" in main and "SettingsActivity::class.java" in main,
    "magnet category has no update/home action": 'putExtra("section", "magnet")' in magnet and 'if (section == "menu")' in settings and 'TextButton(onClick = { finish() }) { Text("首页") }' not in settings,
    "search scanner dismisses marked ads and JS dialogs do not block": "dismissAds()" in search and "onJsAlert" in main and "onJsConfirm" in main,
    "live layout adapts to orientation": "configuration.orientation" in live and "videoHeight" in live and "channelListTop" in live,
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
