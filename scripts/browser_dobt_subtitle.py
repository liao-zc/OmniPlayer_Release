"""Independent Chromium source check for the dobt subtitle search.

The mg.dobt.cc landing page creates its proxy iframe with JavaScript and sets a
short-lived cookie. Forward those landing-page request headers for the iframe
navigation just as the Android app does.
"""
import json
import re
from pathlib import Path
from urllib.parse import urlparse

from playwright.sync_api import sync_playwright
from magnet_hash import canonical_hash

QUERY = "中文字幕"
OUT = Path("manual-shots")
OUT.mkdir(exist_ok=True)

with sync_playwright() as pw:
    browser = pw.chromium.launch(headless=True)
    context = browser.new_context(
        viewport={"width": 360, "height": 800}, device_scale_factor=3, is_mobile=True,
        user_agent="Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
    )
    page = context.new_page()
    row = {"engine": "BT搜索（dobt）", "query": QUERY, "hashes": [], "error": ""}
    try:
        response = page.goto("https://mg.dobt.cc/", wait_until="domcontentloaded", timeout=30000)
        row["homepage_status"] = response.status if response else None
        page.wait_for_timeout(4000)
        outer_url = page.url
        frame_url = next((frame.url for frame in page.frames[1:] if frame.url.startswith("http")), "")
        row["frame_found"] = bool(frame_url)
        if not frame_url:
            raise RuntimeError("Landing page did not create its proxy iframe")

        parsed = urlparse(outer_url)
        cookie = "; ".join(f"{item['name']}={item['value']}" for item in context.cookies([outer_url]))
        headers = {"referer": outer_url, "origin": f"{parsed.scheme}://{parsed.netloc}"}
        if cookie:
            headers["cookie"] = cookie
        def forward_proxy_headers(route):
            forwarded = dict(route.request.headers)
            forwarded.update(headers)
            route.continue_(headers=forwarded)
        page.route(re.compile("^" + re.escape(frame_url) + "$"), forward_proxy_headers)
        response = page.goto(frame_url, wait_until="domcontentloaded", timeout=30000, referer=outer_url)
        page.unroute(frame_url)
        row["proxy_status"] = response.status if response else None
        row["proxy_url"] = page.url
        page.locator('input[type=search],input[type=text]').filter(visible=True).first.fill(QUERY, timeout=20000)
        page.locator('input[type=search],input[type=text]').filter(visible=True).first.press("Enter")
        page.wait_for_timeout(8000)
        html = page.content()
        body = page.locator("body").inner_text(timeout=5000)
        magnets = re.findall(r"(?i)magnet:\?[^\s\"'<>]+", html + "\n" + body)
        row["hashes"] = sorted({value for value in map(canonical_hash, magnets) if value})
        row["magnet_count"] = len(row["hashes"])
        row["title"] = page.title()
        row["visible_text_sample"] = body[:5000]
        (OUT / "browser-dobt-subtitle.html").write_text(html, encoding="utf-8")
        page.screenshot(path=str(OUT / "browser-dobt-subtitle.png"), full_page=True)
    except Exception as error:
        row["error"] = str(error)
        try:
            row["final_url"] = page.url
            row["visible_text_sample"] = page.locator("body").inner_text(timeout=3000)[:5000]
            page.screenshot(path=str(OUT / "browser-dobt-subtitle.png"), full_page=True)
        except Exception:
            pass
    finally:
        (OUT / "browser-dobt-subtitle.json").write_text(json.dumps(row, ensure_ascii=False, indent=2), encoding="utf-8")
        print(json.dumps({key: value for key, value in row.items() if key != "visible_text_sample"}, ensure_ascii=False), flush=True)
        browser.close()

if not row["hashes"]:
    raise SystemExit("Independent Chromium dobt search returned no magnets: " + json.dumps(row, ensure_ascii=False))
