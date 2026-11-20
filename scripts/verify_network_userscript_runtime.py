"""Check that configured userscripts still run through the native media bridge."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]


def read(path: str) -> str:
    text = (ROOT / path).read_text(encoding="utf-8", errors="strict")
    if "\ufffd" in text:
        raise SystemExit(f"Garbled UTF-8 replacement character in {path}")
    return text


runtime = read("network/src/main/java/com/omniplayer/network/NetworkUserScriptRuntime.kt")
activity = read("network/src/main/java/com/omniplayer/network/NetworkNormalVideoProcessor.kt")
settings = read("network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt")
config = read("network/src/main/java/com/omniplayer/network/NetworkScriptConfig.kt")

checks = {
    "userscript metadata parses match, include, require and run-at directives": all(
        token in runtime for token in ("matchRegex", "includeRegex", "requireRegex", "runAtRegex", "fun parse(code: String)")
    ),
    "userscript GM request and storage APIs remain bridged to Android": all(
        token in runtime for token in ("GM_xmlhttpRequest", "GM_getValue", "GM_setValue", "GM_deleteValue", "fun request(payload: String)")
    ),
    "userscript media submissions still enter the native Media3 activity": all(
        token in activity for token in ("onMedia = ::openScriptMedia", "private fun openNativePlayer(media: ResolvedMedia.Direct)", "NetworkPlayerActivity::class.java")
    ) and "fun submitMedia(media: String)" in runtime,
    "script settings continue to select remote or local files": all(
        token in config for token in ("DEFAULT_URL", "useLocalFile", "saveLocal", "saveRemote")
    ) and all(token in settings for token in ("NetworkScriptConfig.saveLocal", "NetworkScriptConfig.saveRemote")),
    "desktop user agent is opt-in and defaults to mobile": "getBoolean(KEY_DESKTOP_UA, false)" in config
    and "if (scriptSource.desktopUserAgent) DESKTOP_USER_AGENT else MOBILE_USER_AGENT" in activity
    and "NetworkScriptConfig.saveDesktopUserAgent" in settings,
    "userscript runtime is released when its WebView closes": "runtime?.release()" in activity and "webView.removeJavascriptInterface(BRIDGE_NAME)" in runtime,
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
if not all(checks.values()):
    raise SystemExit("Network userscript runtime checks failed")
