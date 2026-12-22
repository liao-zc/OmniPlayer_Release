"""Static checks for data-driven and user-defined magnet search adapters."""
from pathlib import Path
import json
import re

ROOT = Path(__file__).resolve().parents[1]
js = (ROOT / "magnet/src/main/assets/magnet-search.js").read_text(encoding="utf-8")
main = (ROOT / "app/src/main/java/com/omniplayer/MainActivity.kt").read_text(encoding="utf-8")
magnet_home = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/MagnetHomeActivity.kt").read_text(encoding="utf-8")
web_controller = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchWebController.kt").read_text(encoding="utf-8")
resource_fallback = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/search/SearchWebResourceFallback.kt").read_text(encoding="utf-8")
catalog_source = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/search/SearchProviderCatalog.kt").read_text(encoding="utf-8")
settings_source = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt").read_text(encoding="utf-8")
availability_source = (ROOT / "magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineAvailability.kt").read_text(encoding="utf-8")
catalog_path = ROOT / "magnet/src/main/assets/features/magnet/search-providers.json"
catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
adapter_test = (ROOT / "magnet/src/androidTest/java/com/omniplayer/SearchAdapterWebViewTest.kt").read_text(encoding="utf-8")
live_test = (ROOT / "app/src/androidTest/java/com/omniplayer/CustomSearchSiteAcceptanceTest.kt").read_text(encoding="utf-8")

site_names = re.compile(r"(?:dobt|ciliduo|hdzu|pomo|bdflixs|clg\.im|0mag|btfox|cilibao)", re.I)
challenge_logic = js.split("function continueGenericVerification()", 1)[1].split("function dismissAds()", 1)[0]
checks = {
    "built-in search provider data is valid and has one default": bool(catalog["providers"]) and sum(bool(item.get("default")) for item in catalog["providers"]) == 1,
    "new bundled sources use generic auto-detected behavior data": all(any(item["homepage"] == url and item.get("introducedRevision") == 2 and not item.get("queryUrl") and not item.get("profile") for item in catalog["providers"]) for url in ("https://0mag.biz/", "https://cilibao.top/", "https://btfox.xyz/")),
    "new source identities stay in feature data, outside shared core": not any(site_names.search(path.read_text(encoding="utf-8")) for path in (ROOT / "app/src/main/java/com/omniplayer/MainActivity.kt", ROOT / "magnet/src/main/assets/magnet-search.js", ROOT / "magnet/src/main/java/com/omniplayer/magnet/search/SearchProviderCatalog.kt", ROOT / "magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt")),
    "provider parser reads feature configuration without site names": "features/magnet/search-providers.json" in catalog_source and not site_names.search(catalog_source),
    "settings resolve profiles through generic provider catalog": "SearchProviderCatalog.load(context)" in settings_source and "profileFor(provider)" in settings_source,
    "shared WebView core contains no provider identities": not site_names.search(main) and not site_names.search(js),
    "custom search submits through a query template or detected form": "provider?.queryUrl" in magnet_home and "searchInputPresenceScript()" in magnet_home and "injectSearch(view, activeQuery" in magnet_home and "form.requestSubmit()" in web_controller,
    "provider behavior is passed as profile data to shared scanner": 'replace("__PROFILE_JSON__", profileJson)' in web_controller and "const requestedProfile = __PROFILE_JSON__" in js,
    "failed common jQuery CDNs use a bundled fallback without provider identities": "jqueryFile" in resource_fallback and 'assets.open("search-vendor/jquery-1.12.4.min.js")' in resource_fallback and not site_names.search(resource_fallback) and "blockedJqueryCdnUsesBundledSearchPageCompatibilityLibrary" in adapter_test,
    "generic scanner extracts magnets from common DOM attributes": all(key in js for key in ("data-magnet", "data-url", "data-clipboard-text", "data-clipboard", "onclick", "input[value]")),
    "detail crawling ranks query matches, result cards, headings, and file signals": "const queryTerms=clean(searchQuery)" in js and "matches*100+resultShape+heading+(fileSignal?50:0)" in js,
    "same-host HTTP detail links upgrade to HTTPS while cross-host links stay excluded": "address.hostname===location.hostname" in js and "address.protocol='https:'" in js and "new URL(href).origin===location.origin" in js,
    "scanner avoids duplicate work while an asynchronous scan is active": "if(running){info();return;}" in js,
    "pagination scans visible page links and invokes generic source-page navigation": "function nextUrl" in js and "window.__fmpNavigateSourcePage" in js and re.search(r"pageUrls\[pageNumber\s*\+\s*1\]\s*=\s*next", magnet_home) is not None,
    "marked ad overlays are removed without removing unrelated dialogs or player UI": "function dismissAds()" in js and "adHint.test" in js and "layer !== document.body" in js,
    "generic verification click requires an explicit verification prompt": "verificationPage" in challenge_logic and "element.offsetWidth>0" in challenge_logic and "button.click()" in challenge_logic and not site_names.search(challenge_logic),
    "challenge navigation stays pending until verification settles": "!verificationPending" in js and "continueGenericVerification();info()" in js,
    "generic detail crawling prioritizes relevant result rows and has a bounded fan-out": "matches*100+resultShape+heading+(fileSignal?50:0)" in js and "slice(0,MAX_DETAIL_LINKS)" in js and "MAX_DETAIL_LINKS=240" in js,
    "search relevance matching tolerates token separators and mixed scripts": "Script=Han" in js and "hits*2>=terms.length" in js and "expectedSourceMatched" in adapter_test,
    "empty magnet searches receive bounded automatic retries": "automaticSearchRetryCount >= 2" in magnet_home and "beginSearch(automaticRetry = true)" in magnet_home,
    "results title names the active search provider": 'title = if (selectedTab == "搜索结果") "搜索结果（$activeProvider）"' in magnet_home,
    "availability refresh checks homepage reachability and disables connection failures": "Jsoup.connect(provider.homepage)" in availability_source and "SearchEngineCheckResult(false" in availability_source,
    "WebView fixture covers generic verification, HTTP detail URLs, and magnet markup": all(x in adapter_test for x in ("genericScannerClicksOnlyExplicitVerificationContinueControl", "http://custom.example/!result", "magnet:?xt=urn:btih:", "onPageFinished")),
    "Chinese verification fixture continues into magnet extraction": all(x in adapter_test for x in ("&#x9a8c;", "&#x8bf7;", "class=\"challenge-c\"", "magnetReceived.await")),
    "live acceptance covers the five requested engines and requires magnets": all(url in live_test for url in ("https://clg.im/", "https://am.cilido.top/", "https://0mag.biz/", "https://cilibao.top/", "https://btfox.xyz/")) and "SW 中文" in live_test and "no magnet results" in live_test,
}

for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + label)

out = ROOT / "manual-shots" / "search-adapter-static-verification.json"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(json.dumps([{"check": label, "passed": passed} for label, passed in checks.items()], ensure_ascii=False, indent=2), encoding="utf-8")
failed = [label for label, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
