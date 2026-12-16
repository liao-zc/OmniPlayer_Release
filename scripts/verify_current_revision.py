from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


live = read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
display = read("core/src/main/java/com/omniplayer/core/preferences/DisplaySettings.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
transfer = read("core/src/main/java/com/omniplayer/core/update/UpdateTransferService.kt")
policy = read("core/src/main/java/com/omniplayer/core/update/UpdateTransferPolicy.kt")
web_player = read("network/src/main/java/com/omniplayer/network/NetworkNormalVideoProcessor.kt")
system_bars = read("core/src/main/java/com/omniplayer/core/ui/EdgeToEdgeSystemBars.kt")
light_surfaces = (
    "app/src/main/java/com/omniplayer/MainActivity.kt",
    "app/src/main/java/com/omniplayer/settings/SettingsActivity.kt",
    "live/src/main/java/com/omniplayer/live/channels/IptvActivity.kt",
    "live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt",
    "movie/src/main/java/com/omniplayer/movie/MovieHomeActivity.kt",
    "movie/src/main/java/com/omniplayer/movie/MovieSettingsActivity.kt",
    "network/src/main/java/com/omniplayer/network/NetworkDetailActivity.kt",
    "network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt",
    "magnet/src/main/java/com/omniplayer/magnet/settings/SearchEngineSettings.kt",
)
checks = {
    "light screens use dark system icons with Android 15 edge-to-edge": "Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM" in system_bars and "isAppearanceLightStatusBars = true" in system_bars and "isAppearanceLightNavigationBars = true" in system_bars and all("useDarkSystemBarIconsOnEdgeToEdge()" in read(path) for path in light_surfaces),
    "live controls sit below the video and remain compact": "BoxWithConstraints(modifier = if (fullScreen) Modifier.fillMaxSize().align(Alignment.Center)" in live and "height(videoHeight + videoControlsHeight)" in live and "Row(Modifier.align(Alignment.BottomCenter)" in live and "setAspectRatioListener" in live and "heightIn(min = 48.dp, max = 58.dp)" in live and "wideLandscapeFitsLetterboxedVideoWithoutExtendingControlBounds" in read("app/src/androidTest/java/com/omniplayer/LiveVideoLayoutPolicyTest.kt"),
    "font chooser uses shared in-app file browser": "DeviceFileBrowserDialog(" in settings and "extensions = setOf(\"ttf\", \"otf\")" in settings and "importCustomFont(fontFile)" in settings and "Text(\"\\u8fd4\\u56de\\u4e0a\\u7ea7\")" in read("core/src/main/java/com/omniplayer/core/ui/DeviceFileBrowserDialog.kt") and "Text(\"\\u53d6\\u6d88\")" in read("core/src/main/java/com/omniplayer/core/ui/DeviceFileBrowserDialog.kt"),
    "obsolete absolute storage shortcut was removed": "getExternalFilesDirs(null)" not in settings and "使用 ${base.absolutePath}" not in settings,
    "background colors are visually distinct and match their labels": all(color in display for color in ("0xFFDCEBFA", "0xFFFFEFD1", "0xFFDDF1DF", "0xFFE5E8EE", "0xFFEBDDF7")) and "drawCircle(DisplaySettings.backgroundColor(value))" in display,
    "updater retries transient network failures and resumes only validated byte ranges": "attempt >= 5" in transfer and 'setRequestProperty("Accept-Encoding", "identity")' in transfer and "UpdateTransferPolicy.plan(code, requestedOffset" in transfer and "fun isRetryableStatus" in policy and "restartFromZero" in policy,
    "updater throttles progress writes and notifications while using a larger transfer buffer": "BUFFER_SIZE = 1024 * 1024" in transfer and "shouldPublishProgress(now, lastProgressAt)" in transfer and "PROGRESS_INTERVAL_MS = 500L" in policy and "prefs.edit().putLong(\"update-bytes\", bytes).apply()" in transfer,
    "script-first providers resume public-media discovery and enabled parser fallbacks when scripts return nothing": "fallbackHandler.postDelayed(scriptResolutionFallback, SCRIPT_RESOLUTION_TIMEOUT_MS)" in web_player and "scriptResolutionFallbackActive = true" in web_player and "startFallbackPages()" in web_player and "scanHandler.post(scanRunnable)" in web_player,
    "updater validates downloaded APK package version and release digest": "validateInstaller(part" in transfer and "info.packageName == packageName" in transfer and "info.versionName?.removePrefix" in transfer and "MessageDigest.getInstance(\"SHA-256\")" in transfer,
}
for title, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + title)
failed = [title for title, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
