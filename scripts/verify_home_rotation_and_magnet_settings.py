"""Runtime UI checks for home rotation and magnet-only settings navigation."""
import json
import re
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from capture_usage_screenshots import adb, find_and_tap, require_visible, screenshot, visible_text, PACKAGE, OUT

checks = []


def tree():
    adb("shell", "uiautomator", "dump", "/sdcard/window.xml")
    return ET.fromstring(adb("shell", "cat", "/sdcard/window.xml"))


def record(name, **details):
    checks.append({"check": name, "passed": True, **details})
    (OUT / "home-rotation-settings-verification.json").write_text(
        json.dumps(checks, ensure_ascii=False, indent=2), encoding="utf-8"
    )


# Some connected-test runners remove the target APK after the final feature
# module suite; install it again before this first UI regression.
adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
adb("shell", "wm", "size", "1080x2400")
adb("shell", "am", "force-stop", PACKAGE)
# Resolve the launcher through Android's normal intent routing. The app id is
# intentionally case-sensitive and differs from the Kotlin namespace.
adb(
    "shell", "am", "force-stop", PACKAGE,
)
launcher = adb(
    "shell", "cmd", "package", "resolve-activity", "--brief",
    "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-p", PACKAGE,
).strip().splitlines()[-1]
if "/" not in launcher:
    raise AssertionError(f"No launcher activity resolved for {PACKAGE}: {launcher}")
adb("shell", "am", "start", "-W", "-n", launcher)
require_visible("电视直播", "磁力播放")
adb("shell", "cmd", "window", "user-rotation", "lock", "1")
time.sleep(1.5)
landscape = tree()
labels = {n.get("text"): n for n in landscape.iter("node") if n.get("text") in ("电视直播", "磁力播放")}
assert set(labels) == {"电视直播", "磁力播放"}, visible_text()
tv_bounds = list(map(int, re.findall(r"\d+", labels["电视直播"].get("bounds", ""))))
magnet_bounds = list(map(int, re.findall(r"\d+", labels["磁力播放"].get("bounds", ""))))
assert len(tv_bounds) == len(magnet_bounds) == 4, (tv_bounds, magnet_bounds)
assert sum(tv_bounds[::2]) < sum(magnet_bounds[::2]), (tv_bounds, magnet_bounds)
screenshot("current-turn-home-landscape.png")
record("home-cards-remain-visible-side-by-side-after-landscape-rotation", tv=tv_bounds, magnet=magnet_bounds)

adb("shell", "cmd", "window", "user-rotation", "lock", "0")
time.sleep(1.5)
require_visible("电视直播", "磁力播放")
find_and_tap("磁力播放")
find_and_tap("设置")
require_visible("磁播设置", "存储位置", "默认搜索引擎", "最大任务数")
local_settings = visible_text()
for forbidden in ("通用设置", "软件说明", "直播设置", "自动检查并提醒更新"):
    assert forbidden not in local_settings, (forbidden, local_settings)
screenshot("current-turn-magnet-only-settings.png")
record("magnet-settings-show-magnet-options-only")

find_and_tap("返回")
find_and_tap("返回主页")
find_and_tap("设置")
require_visible("直播设置", "磁播设置", "通用设置", "软件说明")
record("global-settings-retain-all-four-categories")
print("Home rotation and magnet settings UI checks passed")
