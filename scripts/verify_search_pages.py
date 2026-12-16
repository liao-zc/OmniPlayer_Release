"""Android regression for source-page pagination including a stale advertised total."""
import json
import re
import shlex
import sys
import time
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from capture_usage_screenshots import adb, find_and_tap, require_visible, screenshot, PACKAGE, OUT

def state():
    try:
        return json.loads(adb("shell", "run-as", PACKAGE, "cat", "files/search-check.json"))
    except Exception:
        return {}

def clear_debug_state():
    adb("shell", "run-as", PACKAGE, "rm", "-f", "files/search-check.json", "files/search-web-error.json")

def wait_for_page(page, count):
    end = time.monotonic() + 90
    while time.monotonic() < end:
        current = state()
        if current.get("page") == page and current.get("complete") is True and len(current.get("results", [])) == count:
            return current
        time.sleep(1)
    raise AssertionError({"expected_page": page, "expected_results": count, "state": state()})

def check_page(page, count, first_title=""):
    current = wait_for_page(page, count)
    rows = current["results"]
    identities = [re.search(r"(?i)btih:([0-9a-f]{40})", row["magnet"]).group(1).lower() for row in rows]
    assert len(identities) == len(set(identities)), "Duplicate BTIH is visible in a source page"
    assert current.get("totalPages", 0) >= page, current
    if page == 1:
        assert current.get("totalPages",0) >= 5, "Source page total must not shrink after navigation"
    if count:
        assert first_title in rows[0]["title"], rows[0]
        assert all("magnet:?xt=urn:btih:" in row["magnet"] for row in rows)
        assert all(row.get("bytes", 0) >= 2000000000 and row.get("sizeText", "").startswith("2.3") for row in rows), {"message": "Fixture file size metadata was lost", "rows": rows}
    screenshot(f"source-page-{page}.png")
    return current

adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
adb("reverse", "tcp:8899", "tcp:8899")
adb("shell", "am", "force-stop", PACKAGE)
clear_debug_state()
run_id = time.time_ns()
prefs = f'''<map><string name="search-name">PageTest</string><string name="search-url">http://127.0.0.1:8899/search?q=%s&amp;run={run_id}</string><string name="custom-name">PageTest</string><string name="custom-url">http://127.0.0.1:8899/search?q=%s&amp;run={run_id}</string></map>'''
Path("search-test-prefs.xml").write_text(prefs, encoding="utf-8")
adb("push", "search-test-prefs.xml", "/data/local/tmp/search-test-prefs.xml")
adb("shell", "run-as", PACKAGE, "sh", "-c", shlex.quote("mkdir -p shared_prefs; cat /data/local/tmp/search-test-prefs.xml > shared_prefs/player-settings.xml"))
launch_result = adb("shell", "am", "start", "-S", "-W", "-n", PACKAGE + "/com.omniplayer.MainActivity", "--es", "test-query", "nezha", "--es", "test-engine", "PageTest")
if "has extras" not in launch_result:
    raise AssertionError(f"Search fixture launch did not pass test extras: {launch_result}")
checks=[]
one=check_page(1,37,"nezha-p1-0.mkv")
assert one.get("totalPages")==5, "Fixture should begin with stale source total five"
assert len(one["results"]) > 10, "App imposed a client-side result limit"
find_and_tap("下一页"); two=check_page(2,17,"nezha-p2-0.mp4")
require_visible("第 2 / 5 页", "当前第 2 页，共 5 页")
find_and_tap("排序：匹配度"); require_visible("大小"); screenshot("sort-options-size.png"); find_and_tap("大小")
for page,count,title in [(3,0,""),(4,4,"nezha-p4-0.mkv"),(5,1,"nezha-p5-0.mkv"),(6,1,"nezha-p6-0.mkv"),(7,1,"nezha-p7-0.mkv"),(8,1,"nezha-p8-0.mkv")]:
    find_and_tap("下一页")
    current=check_page(page,count,title)
    if page==3:
        assert current.get("next") and current.get("totalPages",0)>=4, {"message":"Empty source page must retain the next-page action", "state":current}
        checks.append({"check":"empty-source-page-retains-next-page-navigation","passed":True,"page":page})
    if page==6:
        assert current.get("totalPages",0)>=7 and current.get("next"), current
        checks.append({"check":"live-next-link-overrides-stale-five-page-total","passed":True,"page":page})
    if page==8:
        assert current.get("totalPages")==8, current
        checks.append({"check":"source-next-link-reaches-final-page-eight","passed":True,"page":page})
for page,count,title in [(7,1,"nezha-p7-0.mkv"),(6,1,"nezha-p6-0.mkv"),(5,1,"nezha-p5-0.mkv"),(4,4,"nezha-p4-0.mkv"),(3,0,""),(2,17,"nezha-p2-0.mp4"),(1,37,"nezha-p1-0.mkv")]:
    find_and_tap("上一页")
    check_page(page,count,title)
find_and_tap("返回搜索"); require_visible("解析资源")
checks.append({"check":"previous-next-navigation-restores-source-page-results-and-back","passed":True})
(OUT/"pagination-verification.json").write_text(json.dumps(checks,ensure_ascii=False,indent=2),encoding="utf-8")
Path("search-test-prefs.xml").unlink(missing_ok=True)
print("PASS: source pages, no client-side cap, deduplication, stale total recovery through page eight, reverse navigation, and return")
