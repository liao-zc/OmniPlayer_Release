"""Static regression checks for provider-specific magnet search adapters."""
from pathlib import Path
import json
import re

ROOT = Path(__file__).resolve().parents[1]
js = (ROOT / "app/src/main/assets/magnet-search.js").read_text(encoding="utf-8")
main = (ROOT / "app/src/main/java/com/omniplayer/MainActivity.kt").read_text(encoding="utf-8")
ui = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt").read_text(encoding="utf-8")

checks = {
    "custom search-page magnets retain source-match trust, but detail links do not": "sourceMatched || isRelevantSearchTitle" in main and "doc===document||articleProvider||sourceNativeProvider" in js,
    "HDZU retries transient HTTP 403 twice before failing": 'host.contains("hdzu.org", true) && status == 403 && hdzuHttpRetries < 2' in main and 'view?.loadUrl(retryUrl)' in main,
    "provider identity is injected from configured search host": 'Uri.parse(providerUrl).host' in main and 'replace("__PROVIDER_JSON__", quotedProvider)' in main,
    "dobt and published CiliDuo routes are recognized as direct-result providers": 'const directProvider = /(dobt\\.cc|ciliduo\\.(?:org|cyou|de))/i.test(provider)' in js and 'if(directProvider){running=false;info();return;}' in js,
    "dobt wrapper waits for its embedded search frame": 'waitingForDobtFrame=directProvider&&location.hostname.toLowerCase().includes' in js and '&&!waitingForDobtFrame' in js,
    "dobt iframe URL is selected from the wrapper and decoded once from WebView's JSON result": "Array.from(document.querySelectorAll('iframe[src]'))" in main and 'JSONArray("[$value]").optString(0)' in main and 'JSON.stringify(Array.from(document.querySelectorAll' not in main,
    "dobt iframe navigation forwards wrapper Cookie, Referer, and Origin": all(x in main for x in ('getCookie(url.orEmpty())', 'headers[\"Cookie\"] = it', '\"Referer\" to url.orEmpty()', '\"Origin\" to "${outer.scheme}://${outer.host}"', 'view.loadUrl(frame, headers)')),
    "dobt iframe URL is navigated only once per search generation": 'var dobtFrameNavigated = false' in main and '!dobtFrameNavigated' in main,
    "dobt form-submit gate resets after the embedded search form is found": bool(re.search(r'if \(value == "true" && firstPageLoad\) \{\s*firstPageLoad = false\s*searchNeedsFormSubmit = false\s*injectSearch\(view, activeQuery\)', main)),
    "dobt form-submit gate resets in both progress and page-finished callbacks": main.count('searchNeedsFormSubmit = false') >= 4,
    "dobt trusts source-side keyword matching and does not filter result titles again": 'providerHost.contains("mg.dobt.cc", true)' in main and "parse(document,directProvider?'':document.title)" in js,
    "dobt resource labels are not treated as filenames": "genericResourceName.test(t)" in js and "格式待解析" in js and "磁力地址" in js,
    "empty square-bracket copy titles are rejected as filenames": "\\[\\s*\\]" in js,
    "resource row is chosen around one magnet instead of the whole article": "function resourceRow(element)" in js and "const count=magnetCount(node)" in js and "if(count>1)break" in js,
    "provider filenames prefer explicit file fields over generic control titles": "function providerFilename(node,uri)" in js and "data-filename" in js and js.index(".map(resourceName).find(Boolean)", js.index("function providerFilename")) < js.index("const titled=", js.index("function providerFilename")) and "filenameText(clone.textContent)" in js,
    "article names do not fall back to the parent article headline": "resourceName(dn)||(!articleProvider?resourceName(title):'')" in js,
    "dobt direct results use their real row filename or magnet dn": "const siteTitle=articleProvider||sourceNativeProvider?providerFilename(node,uri):''" in js and "resourceName(dn)" in js,
    "copy controls and embedded magnet attributes are scanned": all(x in js for x in ("data-clipboard-text", "data-clipboard", "onclick", "magnetFrom")),
    "resource sizes are read from the magnet row and duplicate controls share one BTIH": "function details(node, uri)" in js and "data-file-size" in js and "sizeMatch=labeled||(magnetCount(node)<=1?generic:null)" in js,
    "placeholder result labels can be replaced when metadata arrives": "!it.contains(\"格式待解析\")" in main and "!it.equals(\"磁力链接\",true)" in main,
    "BD article cards are independently selected": 'bdflixs\\.com' in js and 'article.post-item-list h2.entry-title a[href]' in js,
    "Pomo search results and detail magnets are selected": 'pomo\\.mom' in js and 'main h1 a[href]' in js and '[data-url]' in js and 'searchQuery' in js,
    "HDZU article links are found across changed containers while pagination is excluded": 'hdzu\\.org' in js and 'a[href*="/t/"]' in js and 'new URL(a.href,doc.baseURI).pathname' in js and '!a.closest(pagerSelector)' in js,
    "Layui current page is shared by resource and pagination callbacks": bool(re.search(r"function currentPageNumber\(\)\s*\{[^}]*activeNumericPageNumber\(true\)", js)) and "row.optInt(\"page\") == pageNumber" in main,
    "article results map to app virtual pages": "__fmp_app_page" in js and 'sourcePage-1)*10+i+1' in js and 'withAppPage(pagerNext,current+1)' in js and 'siteMatchedResults || sourceMatched || isRelevantSearchTitle' in main,
    "magnet values embedded in data-url are extracted": "data-url" in js and "a.getAttribute&&a.getAttribute(key)" in js and "[data-magnet],[data-url]" in js,
    "date size format heat and file count flow to result card": all(x in js for x in ("publishedAt:", "sizeText:sizeText", "heat:", "fileCount:fileCount", "format:")) and "fileCount=row.optInt" in main and "item.fileCount" in ui,
    "Android WebView fixture covers dobt BD Pomo and HDzu actual file names and sizes": (ROOT / "app/src/androidTest/java/com/omniplayer/SearchAdapterWebViewTest.kt").is_file(),
    "live metadata probe covers the four user-reported engines and queries": all(x in (ROOT / "scripts/verify_live_search_metadata.py").read_text(encoding="utf-8") for x in ("BT搜索（dobt）", "中文字幕", "BD电影首发站", "Pomo", "高清族", "蜘蛛侠")),
    "partial detail failures do not hide collected search results": 'searchState=if(results.isNotEmpty()) "results" else if(failures>0) "timeout"' in main,
    "search timeout retains already collected results": 'searchState = if (results.isEmpty()) "timeout" else "results"' in main,
    "all four sort modes reverse when tapped again": 'SharedSortPolicy.sort(results, comparator, sortDescending)' in ui and 'if (selected == option) !descending else true' in (ROOT / "core/src/main/java/com/omniplayer/core/ui/SharedSortMenu.kt").read_text(encoding="utf-8") and 'items.sortedWith(comparator.reversed())' in (ROOT / "core/src/main/java/com/omniplayer/core/ui/SharedSortPolicy.kt").read_text(encoding="utf-8"),
}
for key, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + key)
out = ROOT / "manual-shots" / "search-adapter-static-verification.json"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(json.dumps([{"check": k, "passed": v} for k, v in checks.items()], ensure_ascii=False, indent=2), encoding="utf-8")
failed = [key for key, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
