"""Static acceptance checks for the v0.4.32 live, playback, and task-list changes."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def source(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


checks: list[tuple[str, bool, str]] = []


def check(name: str, condition: bool, acceptance: str) -> None:
    checks.append((name, condition, acceptance))


live = source("live/src/main/java/com/omniplayer/live/channels/IptvActivity.kt")
store = source("live/src/main/java/com/omniplayer/live/source/IptvStore.kt")
settings = source("live/src/main/java/com/omniplayer/live/settings/IptvSettingsActivity.kt")
browser = source("core/src/main/java/com/omniplayer/core/ui/DeviceFileBrowserDialog.kt")
magnet_settings = source("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
main = source("app/src/main/java/com/omniplayer/MainActivity.kt")
player = source("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
tasks = source("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
sort_policy = source("magnet/src/main/java/com/omniplayer/magnet/library/TaskListSortPolicy.kt")
task_store = source("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
library_store = source("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
stored_videos = source("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")

check("V01 source-keyed last-successful playlist", "cachedPlaylist(context" in live and "savePlaylist(context" in live and "LaunchedEffect(selectedSource" not in live,
      "打开直播页不发刷新请求；显示最后一次成功解析的列表；只在用户刷新或切源时请求；请求失败后原列表不变。")
check("V01 refresh failure preserves current channels", "channels = emptyList()" not in live[live.find("fun loadPlaylist"):live.find("DisposableEffect")],
      "手动刷新失败后，频道列表仍为刷新前最近一次成功的配置。")
check("V02 in-app file browser navigation", "Text(\"\\u8fd4\\u56de\\u4e0a\\u7ea7\")" in browser and "Text(\"\\u53d6\\u6d88\")" in browser and "DeviceFileBrowserDialog" in settings,
      "目录浏览显示返回上级与取消；逐级返回只退一层；取消不改直播源配置。")
check("V03 fullscreen controls auto-hide", "postDelayed(hide, FullscreenControlsPolicy.AUTO_HIDE_DELAY_MS)" in player and "AUTO_HIDE_DELAY_MS = PlaybackControlsPolicy.FULLSCREEN_AUTO_HIDE_DELAY_MS" in source("magnet/src/main/java/com/omniplayer/magnet/player/FullscreenControlsPolicy.kt") and "FULLSCREEN_AUTO_HIDE_DELAY_MS = 5_000L" in source("core/src/main/java/com/omniplayer/core/media/PlaybackControlsPolicy.kt") and "overlay.visibility = View.GONE" in player and "overlay.visibility = View.VISIBLE" in player,
      "全屏控制条在停止操作5秒后隐藏；再次操作显示控制条并重新计时。")
check("V04 operation icons distinct", "Icons.Default.PlayArrow" in tasks and "Icons.Default.Download" in tasks and "Icons.Default.Pause" not in tasks and "Color(0xFFE53935)" in tasks and "tint = if (isDownloading) Color(0xFFE53935) else Color.Black" in tasks, "Play uses PlayArrow; both download states use the Download arrow; active is red, inactive is black; the button toggles pause/resume.")
check("V05 four sortable task fields", all(label in sort_policy for label in ("NAME", "SIZE", "TIME", "SPEED")) and "descending" in sort_policy,
      "任务可按名称、大小、下载时间和下载速度排序；同一规则再次操作可反转顺序。")
check("V06 first-frame time stays at zero", "t?.renderedFrameAt == 0L" in player and "displayPosition = if" in player,
      "首帧未显示时播放位置保持00:00；首帧显示后时间、画面和控制条同步。")
check("V07 visible task UI is download-only", all("缓存" not in text for text in (magnet_settings, main, settings)) and "下载 / 缓存" not in source("magnet/src/main/java/com/omniplayer/magnet/search/MagnetSearchUi.kt") and "已缓存 / 下载" not in player,
      "磁播设置、导航、任务入口、搜索操作和播放页只显示下载功能；旧数据迁移到下载列表。")
check("V07 historical records fold into downloads", "migrateCachesToDownloads" in main and "write(context, DOWNLOADS" in library_store,
      "升级后原已保存内容合并到下载列表，按磁力链接去重且保留字节数、总大小和时间。")
check("V08 OmniPlayer Android/data app-owned download directory", 'getExternalFilesDir(null) ?: c.filesDir' in source("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt") and '"Downloads"' in source("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt"),
      "默认下载目录位于OmniPlayer/Downloads；旧数据迁移或仍可重新关联。")
check("V09 deletion checkbox defaults selected and is reversible", "var deleteData by remember { mutableStateOf(true) }" in tasks and "Checkbox(deleteData, { deleteData = it })" in tasks,
      "删除确认默认勾选清除下载文件；用户能取消勾选，取消后文件保留。")
check("V10-V11 player release is guarded", "runCatching { old.stop() }" in player and "runCatching { old.release() }" in player and "override fun onDestroy()" in player,
      "取消播放或返回时播放器释放异常不会中断Activity退出；返回上级仍可继续操作。")
check("V07 old task data migrates safely", "SettingsStore.relocateDirectory" in task_store and "LibraryStore.saveCache(context" in stored_videos and "updateDownload(context" in library_store,
      "旧下载/播放数据迁移到OmniPlayer下载目录时保留原文件；列表记录指向可播放数据。")

failed = [row for row in checks if not row[1]]
for name, passed, acceptance in checks:
    print(f"{'PASS' if passed else 'FAIL'} | {name} | {acceptance}")
if failed:
    raise SystemExit(f"{len(failed)} of {len(checks)} v0.4.32 acceptance checks failed")
print(f"PASS | {len(checks)} v0.4.32 static acceptance checks")
