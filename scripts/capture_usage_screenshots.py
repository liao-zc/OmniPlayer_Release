import re
import os
import base64
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path("manual-shots")
OUT.mkdir(exist_ok=True)
PACKAGE = "com.OmniPlayer"


_ui_snapshot = None

def adb(*args: str) -> str:
    global _ui_snapshot
    if os.environ.get('FMP_FAST_UI') == '1':
        if args[:3] == ('shell', 'uiautomator', 'dump'):
            deadline = time.monotonic() + 45
            last_output = ''
            while time.monotonic() < deadline:
                last_output = subprocess.check_output(['adb', 'shell', 'am', 'instrument', '-w', 'com.fmp.inspector/.SnapshotRunner'], text=True, encoding='utf-8', errors='replace')
                match = re.search(r'INSTRUMENTATION_RESULT: tree=(\S+)', last_output)
                if match:
                    _ui_snapshot = base64.b64decode(match.group(1)).decode('utf-8')
                    return 'Actual UI snapshot captured'
                if 'No active UI window' not in last_output:
                    raise RuntimeError('Actual active-window inspection failed: '+last_output)
                time.sleep(.5)
            raise RuntimeError('No active UI window after 45 seconds: '+last_output)
        if args == ('shell', 'cat', '/sdcard/window.xml') and _ui_snapshot is not None:
            return _ui_snapshot
    return subprocess.check_output(["adb", *args], text=True, encoding="utf-8", errors="replace")


def screenshot(name: str) -> None:
    with (OUT / name).open("wb") as image:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=image, check=True)
    print(f"Captured {OUT / name}")


def visible_text() -> str:
    # A freshly installed Compose app can need a few seconds to produce its
    # first frame on the emulator. Retry the transient "No active UI window"
    # response instead of failing the entire screenshot suite immediately.
    deadline = time.monotonic() + 45
    last_error = None
    while time.monotonic() < deadline:
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/window.xml")
            tree = ET.fromstring(adb("shell", "cat", "/sdcard/window.xml"))
            if dismiss_system_anr(tree):
                adb("shell", "uiautomator", "dump", "/sdcard/window.xml")
                tree = ET.fromstring(adb("shell", "cat", "/sdcard/window.xml"))
            return " ".join(node.get("text", "") + " " + node.get("content-desc", "") for node in tree.iter("node"))
        except (subprocess.CalledProcessError, ET.ParseError) as error:
            last_error = error
            time.sleep(1)
    raise RuntimeError(f"Active app window did not become available within 45 seconds: {last_error}")


def dismiss_system_anr(tree: ET.Element) -> bool:
    """Dismiss Android's transient launcher ANR dialog before app UI checks."""
    title = next((node for node in tree.iter("node")
                  if "isn't responding" in node.get("text", "").lower()
                  or "娌℃湁鍝嶅簲" in node.get("text", "")), None)
    if title is None:
        return False
    parents = {child: parent for parent in tree.iter() for child in parent}
    target = next((node for node in tree.iter("node")
                   if node.get("resource-id") == "android:id/aerr_wait"
                   or node.get("text", "").strip().lower() == "wait"), None)
    while target is not None and target.get("clickable") != "true":
        target = parents.get(target)
    if target is None:
        return False
    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", target.get("bounds", ""))
    if not bounds:
        return False
    x1, y1, x2, y2 = map(int, bounds.groups())
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(2)
    return True


def require_visible(*labels: str) -> None:
    visible = visible_text()
    missing = [label for label in labels if label not in visible]
    if missing:
        raise RuntimeError(f"Expected visible app controls {missing}; UI dump was: {visible}")


def find_and_tap(label: str, _attempt: int = 0) -> None:
    adb("shell", "uiautomator", "dump", "/sdcard/window.xml")
    xml = adb("shell", "cat", "/sdcard/window.xml")
    tree = ET.fromstring(xml)
    if dismiss_system_anr(tree):
        if _attempt < 8:
            return find_and_tap(label, _attempt + 1)
        raise RuntimeError(f"System ANR dialog kept obscuring app UI while looking for: {label}")
    candidates = []
    for node in tree.iter("node"):
        values = (node.get("text", ""), node.get("content-desc", ""), node.get("hintText", ""))
        if not any(label in value for value in values):
            continue
        match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if match:
            x1, y1, x2, y2 = map(int, match.groups())
            if x2 > x1 and y2 > y1:
                candidates.append((not any(value == label for value in values), (x2 - x1) * (y2 - y1), x1, y1, x2, y2))
    if not candidates and _attempt < 8:
        size = adb('shell', 'wm', 'size')
        width, height = map(int, re.findall(r'(\d+)x(\d+)', size)[-1])
        scrollables = []
        for node in tree.iter('node'):
            if node.get('scrollable') == 'true':
                bounds = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds', ''))
                if bounds:
                    x1, y1, x2, y2 = map(int, bounds.groups())
                    if y2-y1 > 100 and x2-x1 > 100: scrollables.append((x1,y1,x2,y2))
        if scrollables:
            x1,y1,x2,y2 = max(scrollables, key=lambda b:(b[2]-b[0])*(b[3]-b[1]))
            x = (x1+x2)//2
            adb('shell','input','swipe',str(x),str(y1+int((y2-y1)*.85)),str(x),str(y1+int((y2-y1)*.2)),'400')
        else:
            adb('shell', 'input', 'swipe', str(width//2), str(int(height*.65)), str(width//2), str(int(height*.3)), '400')
        time.sleep(.5)
        return find_and_tap(label, _attempt+1)
    if not candidates:
        raise RuntimeError(f"Could not find UI element: {label}; visible text: {visible_text()}")
    _, _, x1, y1, x2, y2 = min(candidates)
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(1)


def main() -> None:
    adb("wait-for-device")
    adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
    adb("shell", "wm", "size", "1080x2400")
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/com.omniplayer.MainActivity")
    time.sleep(7)
    require_visible("输入影片或资源名称", "粘贴磁力链接", "解析资源", "搜索", "播放", "下载", "收藏")
    screenshot("01-home-keyword.png")

    find_and_tap("输入影片或资源名称")
    adb("shell", "input", "text", "Big%ssBuck%ssBunny")
    time.sleep(2)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(2)
    screenshot("02-keyword-entered.png")

    find_and_tap("选择搜索引擎")
    time.sleep(1)
    require_visible("clg.im", "BT搜索（dobt）", "BD电影首发站", "Pomo", "高清族", "自定义搜索引擎")
    screenshot("03-engine-settings.png")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    find_and_tap("执行关键词搜索")
    time.sleep(3)
    require_visible("搜索结果", "返回")
    screenshot("04-in-app-results.png")
    time.sleep(26)
    require_visible("搜索结果")
    screenshot("07-search-no-result.png")
    find_and_tap("返回首页")

    find_and_tap("播放")
    require_visible("播放列表")
    screenshot("08-playback-list.png")
    find_and_tap("下载")
    require_visible("下载任务")
    screenshot("09-download-list.png")
    find_and_tap("收藏")
    require_visible("我的收藏")
    screenshot("10-favorites-list.png")
    find_and_tap("搜索")

    find_and_tap("magnet 链接")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    screenshot("05-magnet-entry.png")
    test_magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", test_magnet, "-n", f"{PACKAGE}/com.omniplayer.MainActivity")
    time.sleep(5)
    require_visible("正在解析磁力资源", "正在连接种子")
    screenshot("06-torrent-progress.png")


if __name__ == "__main__":
    main()