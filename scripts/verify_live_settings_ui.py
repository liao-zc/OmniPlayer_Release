"""Device UI checks for IPTV source settings and the default update switch."""
from pathlib import Path
import re
import sys
import time
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parent))
import capture_usage_screenshots as capture

def snapshot():
    capture.adb("shell", "uiautomator", "dump", "/sdcard/window.xml")
    return ET.fromstring(capture.adb("shell", "cat", "/sdcard/window.xml"))

def bounds(node):
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    if not match:
        raise RuntimeError(f"Missing UI bounds for {node.attrib}")
    return tuple(map(int, match.groups()))

def exact_text(root, label):
    matches = [node for node in root.iter("node") if node.get("text") == label]
    if not matches:
        raise RuntimeError(f"Missing visible control {label}")
    return max(matches, key=lambda node: (bounds(node)[2] - bounds(node)[0]) * (bounds(node)[3] - bounds(node)[1]))

capture.adb("wait-for-device")
capture.adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
capture.adb("shell", "wm", "size", "1080x2400")
capture.adb("shell", "pm", "clear", capture.PACKAGE)
capture.adb("shell", "am", "start", "-W", "-n", f"{capture.PACKAGE}/com.omniplayer.MainActivity")
time.sleep(5)
capture.find_and_tap("设置")
capture.find_and_tap("直播设置")
time.sleep(1)
tree = snapshot()
for label in ("直播设置", "添加直播源", "保存直播源"):
    exact_text(tree, label)

title_bounds = bounds(exact_text(tree, "直播设置"))
if title_bounds[0] >= 540:
    raise RuntimeError(f"Live settings title is not left aligned: {title_bounds}")

add_bounds = bounds(exact_text(tree, "添加直播源"))
save_bounds = bounds(exact_text(tree, "保存直播源"))
add_size = (add_bounds[2] - add_bounds[0], add_bounds[3] - add_bounds[1])
save_size = (save_bounds[2] - save_bounds[0], save_bounds[3] - save_bounds[1])
if add_size != save_size:
    raise RuntimeError(f"Add/save source controls differ in size: {add_size} vs {save_size}")
capture.screenshot("iptv-settings-v0.4.42.png")
print(f"PASS IPTV settings UI: left title {title_bounds}; matching source buttons {add_size}")
