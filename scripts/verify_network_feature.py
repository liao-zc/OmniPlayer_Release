"""Static acceptance checks for the isolated Network Playback feature."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8")
settings = read("settings.gradle.kts")
app_gradle = read("app/build.gradle.kts")
home = read("app/src/main/java/com/omniplayer/MainActivity.kt")
global_settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
sites = read("network/src/main/java/com/omniplayer/network/NetworkSites.kt")
network_home = read("network/src/main/java/com/omniplayer/network/NetworkHomeActivity.kt")
network_settings = read("network/src/main/java/com/omniplayer/network/NetworkSettingsActivity.kt")
network_player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
manifest = read("network/src/main/AndroidManifest.xml")

expected = {
    'NetworkSite("iqiyi", "爱奇艺", "https://www.iqiyi.com/"',
    'NetworkSite("tencent", "腾讯视频", "https://v.qq.com/"',
    'NetworkSite("youku", "优酷", "https://youku.com/"',
    'NetworkSite("mango", "芒果TV", "https://www.mgtv.com/"',
    'NetworkSite("bilibili", "bilibili", "https://www.bilibili.com/"',
    'NetworkSite("1905", "1905", "https://vip.1905.com/"',
    'NetworkSite("ixigua", "西瓜视频", "https://www.ixigua.com/"',
}
checks = {
    "network is a Gradle library composed by app": 'include(":app", ":core", ":magnet", ":live", ":network"' in settings and 'implementation(project(":network"))' in app_gradle,
    "home has an independent Network Playback entry": "NetworkHomeActivity::class.java" in home and 'Text("网络播放"' in home,
    "global settings links the separate network settings screen": 'SettingCategory("网络播放设置"' in global_settings and "NetworkSettingsActivity::class.java" in global_settings,
    "all seven requested video sites are built in": all(row in sites for row in expected),
    "search URLs encode terms and search history retains at most 50 terms": 'Uri.encode(query)' in sites and '.take(50)' in sites and "clearHistory(context" in sites,
    "network home has search, history, site selector and a WebView": all(token in network_home for token in ("Icons.Default.Search", "Icons.Default.History", "DropdownMenu", "AndroidView", "site.searchUrl(value)", "site.homepage")),
    "WebView has no JavaScript bridge and disallows local file access": "addJavascriptInterface" not in network_home and "settings.allowFileAccess = false" in network_home and "settings.allowContentAccess = false" in network_home,
    "users can add, edit, enable and delete custom websites": all(token in network_settings for token in ("添加视频网站", "编辑视频网站", "Switch(checked", "Icons.Default.Delete", "NetworkSites.save")),
    "download destination can be chosen and direct downloads use the chosen folder": "OpenDocumentTree()" in network_settings and "NetworkSites.downloadTree" in network_home and "DocumentFile.fromTreeUri" in network_home,
    "direct user-accessible media links use a separate Media3 player": "NetworkPlayerActivity::class.java" in network_home and "androidx.media3.exoplayer.ExoPlayer" in network_player and "PlayerView" in network_player,
    "site playback stays in the official site and no VIP parser executes": "NetworkPlayerActivity" in manifest and "本版本不提供绕过会员、DRM" in network_settings and "video_vip.user.js" not in network_home + network_settings,
    "network activity declarations stay inside the network library": all(activity in manifest for activity in ("NetworkHomeActivity", "NetworkSettingsActivity", "NetworkPlayerActivity")),
}
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
if not all(checks.values()):
    raise SystemExit("Network feature acceptance checks failed")
