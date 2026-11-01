"""Exercise the user's four search sources inside the APK and record title/size extraction."""
import json
import re
import shlex
import time
from pathlib import Path

from capture_usage_screenshots import adb, screenshot, PACKAGE, OUT

CASES = [
    ("BT搜索（dobt）", "中文字幕"),
    ("BD电影首发站", "蜘蛛侠"),
    ("Pomo", "蜘蛛侠"),
    ("高清族", "蜘蛛侠"),
]
PLACEHOLDER = re.compile(r"^(?:磁力(?:链接|地址)?|magnet(?:\s*link)?|下载|复制|待获取文件名|磁力资源|格式待解析)(?:\s*[·:：|—-]\s*(?:格式待解析|待解析|未知格式))?$", re.I)
OUT.mkdir(exist_ok=True)
rows = []

adb("install", "-r", "app/build/outputs/apk/debug/app-debug.apk")
for index, (engine, query) in enumerate(CASES, 1):
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "run-as", PACKAGE, "rm", "-f", "files/search-check.json")
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/com.omniplayer.MainActivity",
        "--es", "test-engine", shlex.quote(engine), "--es", "test-query", shlex.quote(query))
    state = {}
    deadline = time.monotonic() + 100
    while time.monotonic() < deadline:
        try:
            state = json.loads(adb("shell", "run-as", PACKAGE, "cat", "files/search-check.json"))
        except Exception:
            state = {}
        if state.get("engine") == engine and state.get("complete"):
            break
        time.sleep(1)
    screenshot(f"metadata-{index}-{engine}.png")
    results = state.get("results", [])
    invalid_names = [item for item in results if not item.get("title", "").strip() or PLACEHOLDER.fullmatch(item.get("title", "").strip())]
    missing_sizes = [item for item in results if not item.get("sizeText", "").strip() and int(item.get("bytes", 0) or 0) <= 0]
    missing_magnets = [item for item in results if not item.get("magnet", "").lower().startswith("magnet:?")]
    report = {
        "engine": engine, "query": query, "complete": bool(state.get("complete")),
        "state": state.get("state", "unavailable"), "resultCount": len(results),
        "message": state.get("message", ""), "next": state.get("next", ""), "page": state.get("page"),
        "invalidNameCount": len(invalid_names), "missingSizeCount": len(missing_sizes),
        "missingMagnetCount": len(missing_magnets), "results": results,
        "passed": bool(state.get("complete") and results and not invalid_names and not missing_sizes and not missing_magnets),
    }
    rows.append(report)
    (OUT / "live-search-metadata.json").write_text(json.dumps(rows, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({key: report[key] for key in ("engine", "query", "complete", "state", "resultCount", "invalidNameCount", "missingSizeCount", "missingMagnetCount", "passed")}, ensure_ascii=False), flush=True)

failures = [item["engine"] for item in rows if not item["passed"]]
if failures:
    raise SystemExit("Live search metadata did not pass for: " + ", ".join(failures))
