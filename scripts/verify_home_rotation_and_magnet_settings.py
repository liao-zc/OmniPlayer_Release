"""Runtime UI checks for home rotation and magnet-only settings navigation."""
import json
import re
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from capture_usage_screenshots import adb, find_and_tap, require_visible, screenshot, visible_text, PACKAGE, OUT

checks = []
TV = "\u7535\u89c6\u76f4\u64ad"
MAGNET = "\u78c1\u529b\u64ad\u653e"
SETTINGS = "\u8bbe\u7f6e"


def tree():
    adb("shell", "uiautomator", "dump", "/sdcard/window.xml")
    return ET.fromstring(adb("shell", "cat", "/sdcard/window.xml"))


def record(name, **details):
    checks.append({"check": name, "passed": True, **details})
    (OUT / "home-rotation-settings-verification.json").write_text(
        json.dumps(checks, ensure_ascii=False, indent=2), encoding="utf-8"
    )


adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
adb("shell", "wm", "size", "1080x2400")
adb("shell", "am", "force-stop", PACKAGE)
launcher = adb(
    "shell", "cmd", "package", "resolve-activity", "--brief",
    "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", PACKAGE,
).strip().splitlines()[-1]
if "/" not in launcher:
    raise AssertionError(f"No launcher activity resolved for {PACKAGE}: {launcher}")
adb("shell", "am", "start", "-S", "-W", "-n", launcher)
require_visible(TV, MAGNET)
adb("shell", "cmd", "window", "user-rotation", "lock", "1")
time.sleep(1.5)
landscape = tree()
labels = {n.get("text"): n for n in landscape.iter("node") if n.get("text") in (TV, MAGNET)}
assert set(labels) == {TV, MAGNET}, visible_text()
tv_bounds = list(map(int, re.findall(r"\d+", labels[TV].get("bounds", ""))))
magnet_bounds = list(map(int, re.findall(r"\d+", labels[MAGNET].get("bounds", ""))))
assert len(tv_bounds) == len(magnet_bounds) == 4, (tv_bounds, magnet_bounds)
assert sum(tv_bounds[::2]) < sum(magnet_bounds[::2]), (tv_bounds, magnet_bounds)
screenshot("current-turn-home-landscape.png")
record("home-cards-remain-visible-side-by-side-after-landscape-rotation", tv=tv_bounds, magnet=magnet_bounds)

adb("shell", "cmd", "window", "user-rotation", "lock", "0")
time.sleep(1.5)
require_visible(TV, MAGNET)
find_and_tap(MAGNET)
find_and_tap(SETTINGS)
require_visible("\u78c1\u64ad\u8bbe\u7f6e", "\u4e0b\u8f7d\u4f4d\u7f6e", "\u6dfb\u52a0\u641c\u7d22\u5f15\u64ce", "\u6700\u5927\u4efb\u52a1\u6570")
local_settings = visible_text()
assert "\u9ed8\u8ba4\u641c\u7d22\u5f15\u64ce" not in local_settings, local_settings
for forbidden in ("\u901a\u7528\u8bbe\u7f6e", "\u8f6f\u4ef6\u8bf4\u660e", "\u76f4\u64ad\u8bbe\u7f6e", "\u81ea\u52a8\u68c0\u67e5\u5e76\u63d0\u9192\u66f4\u65b0"):
    assert forbidden not in local_settings, (forbidden, local_settings)
screenshot("current-turn-magnet-only-settings.png")
record("magnet-settings-show-magnet-options-only")

find_and_tap("\u8fd4\u56de")
find_and_tap("\u8fd4\u56de\u4e3b\u9875")
find_and_tap(SETTINGS)
require_visible("\u76f4\u64ad\u8bbe\u7f6e", "\u78c1\u64ad\u8bbe\u7f6e", "\u901a\u7528\u8bbe\u7f6e", "\u8f6f\u4ef6\u8bf4\u660e")
record("global-settings-retain-all-four-categories")
print("Home rotation and magnet settings UI checks passed")
