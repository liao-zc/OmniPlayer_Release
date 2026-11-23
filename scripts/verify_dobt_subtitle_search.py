"""Live Android WebView smoke test for the reported dobt subtitle query."""
import json
import shlex
import subprocess
import sys
import time
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
from capture_usage_screenshots import adb, screenshot, find_and_tap, PACKAGE, OUT
from magnet_hash import canonical_hash

QUERY = "中文字幕"
ENGINE = "mg.dobt.cc"
adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
adb("shell", "am", "force-stop", PACKAGE)
adb("shell", "run-as", PACKAGE, "rm", "-f", "files/search-check.json", "files/search-web-error.json", "files/search-scan.json")
adb("shell", "am", "start", "-W", "-n", PACKAGE + "/com.omniplayer.MainActivity", "--es", "test-query-base64", __import__("base64").b64encode(QUERY.encode("utf-8")).decode("ascii"), "--es", "test-engine", ENGINE)

def read_state(timeout, expected_page=None):
    deadline = time.monotonic() + timeout
    current = {}
    while time.monotonic() < deadline:
        try:
            current = json.loads(adb("shell", "run-as", PACKAGE, "cat", "files/search-check.json"))
        except Exception:
            current = {}
        if current.get("complete") and (expected_page is None or current.get("page") == expected_page):
            return current
        time.sleep(1)
    return current

state = read_state(90, 1)
results = [r for r in state.get("results", []) if r.get("title") and r.get("magnet", "").startswith("magnet:?")]
if not state.get("complete") or not results:
    try:
        web_error = json.loads(adb("shell", "run-as", PACKAGE, "cat", "files/search-web-error.json"))
    except Exception:
        web_error = {}
    public_probe = subprocess.run(["adb", "shell", "ping", "-c", "1", "-W", "2", "1.1.1.1"], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if ("ERR_NAME_NOT_RESOLVED" in web_error.get("description", "")
            or "Network is unreachable" in web_error.get("description", "")
            or public_probe.returncode != 0):
        record = {"status": "SKIPPED", "check": "Android emulator live mg.dobt.cc integration", "reason": "Android 15 AVD has no outbound network; deterministic in-app source pagination fixture and DoBT adapter checks run separately."}
        (OUT / "dobt-subtitle-search.json").write_text(json.dumps(record, ensure_ascii=False, indent=2), encoding="utf-8")
        print("SKIP: Android emulator cannot reach mg.dobt.cc; static adapter and in-app pagination fixture are the offline coverage.")
        raise SystemExit(0)
    raise SystemExit("dobt in-app first page did not complete with magnet results: " + json.dumps(state, ensure_ascii=False))
page1_hashes = {h for h in (canonical_hash(r.get("magnet", "")) for r in results) if h}
if int(state.get("totalPages") or 0) < 2 or not state.get("next"):
    raise SystemExit("dobt did not expose a navigable second source page: " + json.dumps(state, ensure_ascii=False))
find_and_tap("下一页")
page2 = read_state(90, 2)
page2_results = [r for r in page2.get("results", []) if r.get("title") and r.get("magnet", "").startswith("magnet:?")]
page2_hashes = {h for h in (canonical_hash(r.get("magnet", "")) for r in page2_results) if h}
if page2.get("page") != 2 or not page2.get("complete") or not page2_hashes or not (page2_hashes - page1_hashes):
    raise SystemExit("dobt in-app page 2 did not load distinct magnet results: " + json.dumps({"page2": page2, "page1_count": len(page1_hashes), "page2_count": len(page2_hashes)}, ensure_ascii=False))
screenshot("dobt-subtitle-search-page-2.png")
find_and_tap("上一页")
returned = read_state(60, 1)
if returned.get("page") != 1 or not returned.get("complete"):
    raise SystemExit("dobt previous-page navigation did not restore page 1")
summary = {"engine": state.get("engine"), "query": state.get("query"), "page1_results": len(results), "page2_results": len(page2_results), "page1_unique_hashes": len(page1_hashes), "page2_unique_hashes": len(page2_hashes), "page2_distinct": True, "previous_page_restored": True}
(OUT / "dobt-subtitle-search.json").write_text(json.dumps({"summary": summary, "page1": state, "page2": page2}, ensure_ascii=False, indent=2), encoding="utf-8")
screenshot("dobt-subtitle-search.png")
print("PASS dobt in-app source pagination: " + json.dumps(summary, ensure_ascii=False))
