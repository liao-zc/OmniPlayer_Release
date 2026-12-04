"""Device UI checks for IPTV source settings and the per-source update switch."""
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
capture.find_and_tap("\u8bbe\u7f6e")
capture.find_and_tap("\u76f4\u64ad\u8bbe\u7f6e")
time.sleep(1)
tree = snapshot()
title = exact_text(tree, "\u76f4\u64ad\u8bbe\u7f6e")
add = exact_text(tree, "\u6dfb\u52a0\u76f4\u64ad\u6e90")
exact_text(tree, "\u76f4\u64ad\u6e90\u7ba1\u7406")
if bounds(title)[0] >= 540:
    raise RuntimeError(f"Live settings title is not left aligned: {bounds(title)}")
capture.screenshot("iptv-settings-v0.5.97.png")

# Edit first configured source and verify its save action and per-source option.
edit_nodes = [node for node in tree.iter("node") if node.get("content-desc", "").startswith("\u7f16\u8f91")]
if not edit_nodes:
    raise RuntimeError("No editable live source is visible")
x1, y1, x2, y2 = bounds(edit_nodes[0])
capture.adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
time.sleep(1)
edit_tree = snapshot()
save = exact_text(edit_tree, "\u4fdd\u5b58")
exact_text(edit_tree, "\u5237\u65b0\u76f4\u64ad\u6e90\u65f6\u4f18\u5316\u9891\u9053\u5217\u8868")
print(f"PASS IPTV settings UI: left title {bounds(title)}; add button {bounds(add)}; edit save {bounds(save)}")
