"""Focused static checks for the current Bilibili and magnet-settings changes."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8")
adapter = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt") + "\n" + read(
    "network/src/main/java/com/omniplayer/network/NetworkSearchStrategy_Bilibili.kt"
)
network_tests = read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
settings_tests = read("app/src/androidTest/java/com/omniplayer/MagnetSettingsEncodingTest.kt")
workflow = read(".github/workflows/network-site-acceptance.yml")

checks = {
    "magnet settings UI checks the actual settings page": "magnetSettingsScreenShowsReadableChineseLabels" in settings_tests and "SettingsActivity" in settings_tests,
    "magnet settings UI checks its readable Chinese controls": all(value in settings_tests for value in ("磁播设置", "存储位置", "选择下载文件夹", "保存磁播设置")),
    "legacy av lookup tries official web and Android view APIs": all(value in adapter for value in ("bilibiliViewRequestUrls", "x/web-interface/view/detail?aid=", "x/v2/view?aid=")),
    "wrapped Android View response is covered by a unit test": "unwrapBilibiliViewData" in adapter and "bilibiliLegacyAvViewFallsBackToPublicAndroidMetadataShape" in network_tests,
    "network acceptance uses the configured Windows API 35 emulator runner": "runs-on: [self-hosted, Windows, X64, omniplayer-release]" in workflow and "Run Bilibili acceptance on API 35 emulator" in workflow and "NetworkBilibiliLiveAcceptanceTest" in workflow,
    "network acceptance runs app and feature instrumentation tests": ":app:connectedFullAcceptanceTest" in workflow,
}

for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + label)
failed = [label for label, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))
