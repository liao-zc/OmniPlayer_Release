"""Run consolidated static source-contract checks formerly split by release version."""
from pathlib import Path

def run_v0429():
    """Focused acceptance checks for the v0.4.29 user changes."""
    from pathlib import Path
    import json
    ROOT=Path(__file__).resolve().parents[1]
    def read(path): return (ROOT/path).read_text(encoding="utf-8")
    display=read("core/src/main/java/com/omniplayer/core/preferences/DisplaySettings.kt")
    main=read("app/src/main/java/com/omniplayer/MainActivity.kt")
    search=read("magnet/src/main/assets/magnet-search.js")
    live=read("live/src/main/java/com/omniplayer/live/player/IptvPlayerActivity.kt")
    managed=read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
    player=read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
    gesture=read("core/src/main/java/com/omniplayer/core/media/PlayerUi.kt")
    policy=read("core/src/main/java/com/omniplayer/core/media/FullscreenPlaybackPolicy.kt")
    xml=read("magnet/src/main/res/layout/player_overlay_controls.xml")
    gesture_tests=read("core/src/test/java/com/omniplayer/FullscreenPlaybackGestureTest.kt")
    fixture=read("scripts/search_page_fixture.py")
    pagination_test=read("scripts/verify_search_pages.py")
    checks={
     "background choice chip fills each swatch with its configured exact color and visible outline": "drawCircle(DisplaySettings.backgroundColor(value))" in display and "Color(0xFF667085)" in display and "backgroundChoices" in display,
     "dobt/clg pager total grows from actual next links beyond stale source total": "sourceNativeProvider" in search and "current+(next?1:0)" in search and "pageUrls[pageNumber + 1] = next" in main and "sourcePages = maxOf(sourcePages, pageNumber + 1)" in main,
     "pagination fixture exercises stale five-page total with JavaScript-only next clicks through page eight": all(token in fixture for token in ("Total 5 pages", "page<8", "javascript:void(0)", "layui-laypage-curr", "atob(x.uri)")) and all(token in pagination_test for token in ("nezha-p6-0.mkv","nezha-p7-0.mkv","nezha-p8-0.mkv")),
     "live control bar sits below the fitted video area": "LiveVideoLayoutPolicy.fit(maxWidth.value" in live and "Row(Modifier.align(Alignment.BottomCenter)" in live and "val videoBounds = Modifier.align(if (fullScreen) Alignment.Center else Alignment.TopCenter).width(fitted.width.dp).height(fitted.height.dp)" in live,
     "task list first row is checkbox plus filename and second row holds open pause delete and compact stats": "Checkbox(entry.source in selected" in managed and "Text(displayedTitle, Modifier.weight(1f), maxLines = 1" in managed and "Icon(Icons.Default.PlayArrow" in managed and "Icon(Icons.Default.Delete" in managed and "compactRate(currentRate)" in managed and "${percent}%" in managed and "if (!compactTask && entry.unplayableReason.isNotBlank()) TextButton" in managed,
     "fullscreen swipe and buttons use five second seeks": "FullscreenPlaybackPolicy.seekForSwipe" in gesture and "SEEK_STEP_MS = 5_000L" in policy and "FullscreenPlaybackPolicy.rewindTarget(active.currentPosition)" in player and "FullscreenPlaybackPolicy.forwardTarget(active.currentPosition" in player,
     "seek/pause/play render large feedback with requested playback time": all(token in gesture for token in ("Icons.Default.FastRewind", "Icons.Default.FastForward", "Icons.Default.Pause", "Icons.Default.PlayArrow", "size(56.dp)", "formatPlaybackTime(position)")),
     "instrumentation checks five-second motion and clamped ends": all(token in gesture_tests for token in ("tc053_8_forwardUsesFiveSecondStep","tc053_9_rewindUsesFiveSecondStep","55_000L","65_000L","118_000L")),
     "build version advanced for this user-visible release": int(__import__("re").search(r"versionCode\s*=\s*(\d+)", read("app/build.gradle.kts")).group(1)) >= 79 and tuple(map(int, __import__("re").search(r'versionName\s*=\s*"(\d+\.\d+\.\d+)"', read("app/build.gradle.kts")).group(1).split("."))) >= (0, 4, 38),
    }
    for name,passed in checks.items(): print(("PASS" if passed else "FAIL")+"\t"+name)
    failed=[name for name,passed in checks.items() if not passed]
    if failed: raise SystemExit("Failed checks: "+"; ".join(failed))

def run_v0430():
    """Focused regression checks for OmniPlayer v0.4.30 changes."""
    from pathlib import Path
    import json

    ROOT = Path(__file__).resolve().parents[1]
    def read(path):
        return (ROOT / path).read_text(encoding="utf-8-sig")

    tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
    source = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentFileDataSource.kt")
    stream = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentHttpStream.kt")
    trackers = read("magnet/src/main/java/com/omniplayer/magnet/engine/TrackerDirectory.kt")
    layouts = [read("magnet/src/main/res/layout/player_controls.xml"), read("magnet/src/main/res/layout/player_overlay_controls.xml")]
    search = read("magnet/src/main/assets/magnet-search.js")
    activity = read("app/src/main/java/com/omniplayer/MainActivity.kt")
    fixture = read("scripts/search_page_fixture.py")
    pagination = read("scripts/verify_search_pages.py")
    build = read("app/build.gradle.kts")
    checks = {
        "dobt JS-only pager clicks numeric and next anchors while stale source totals grow": "window.__fmpNavigateSourcePage=function(targetPage)" in search and "button.click()" in search and 'href=\"javascript:void(0)\"' in fixture and "if (next.isNotBlank())" in activity and "sourcePages = maxOf(sourcePages, pageNumber + 1)" in activity and "nezha-p8-0.mkv" in pagination,
        "Layui and JS-only page numbers stay aligned for empty pages": "function activeNumericPageNumber(includeLayui)" in search and "activeNumericPageNumber(true)" in search and "${pagerSelector} .layui-laypage-curr" in search and "window.__fmpAppPage=target" in search and "parseInt(window.__fmpAppPage||'',10)" in search,
        "pagination recognizes layui laypage containers and labels without an app-only total": ".layui-laypage" in search and "|laypage)" in search and "layui-laypage" in fixture,
        "dobt timeout and transient server errors retry at most twice before stable failure UI": "dobtPageRetries >= 2" in activity and "scheduleDobtRetry(view, request.url.toString())" in activity and "status == 408 || status == 429 || status in 500..599" in activity and "searchComplete = false" in activity,
        "previous-file button is first in standard and overlay control rows": all(layout.index('android:id="@+id/player_previous"') < layout.index(f'android:id="@+id/{rewind}"') for layout, rewind in zip(layouts, ("exo_rew", "player_rewind"))),
        "AVI random access cannot expire speculative read-ahead deadlines together": "Speculative deadlines for many large BT pieces expire" in source and "handle.piecePriority(piece, Priority.TOP_PRIORITY)" in source and "handle.setPieceDeadline(piece, 0)" in source and "val ahead = (64L * 1024 * 1024 / pieceLength)" not in source,
        "stream keeps sequential startup until first frame while seeks reset and prioritize the requested range":
            "if (task.renderedFrameAt > 0L) {" in tasks and
            "task.sequentialStartupActive = false" in tasks and
            "task.lastSeekPositionMs = positionMs" in tasks and
            "handle.clearPieceDeadlines()" in tasks and
            "handle.piecePriority(wantedPiece, Priority.TOP_PRIORITY)" in tasks and
            "handle.setSequentialRange(requestedPiece, lastPiece)" in tasks and
            "task.streamRangeStart = requestedPiece" in tasks and
            "handle.piecePriority(requestedPiece, Priority.TOP_PRIORITY)" in tasks and
            "handle.setPieceDeadline(requestedPiece, 0)" in tasks and
            "prioritizeReadPosition(task, offset)" in stream,
        "low-rate connected tasks trigger DHT only after sustained low supply": "task.payloadRate in 1 until 1024" in tasks and "now - task.lowSupplySince >= 15_000" in tasks and "noPeer || stalled || lowSupply || missingReadPiece -> 6_000" in tasks,
        "tracker refresh tries multiple HTTPS endpoints and preserves cached list on failure": "ENDPOINTS = listOf(" in trackers and trackers.count("https://") >= 4 and "return cached" in trackers,
        "peer snapshots are stored every 30 seconds while reconnect cadence remains 10 seconds": "ticks % 60 == 0" in tasks and "ticks % 20 == 0 && !task.complete && task.payloadRate < 1024" in tasks,
        "task and library writes are coalesced while completion is persisted immediately": "if (ticks % 5 == 0 || completionJustReached)" in tasks and "if (ticks % 4 == 0) schedule()" in tasks and "if (ticks++ % 20 == 0 || completionJustReached) persist()" in tasks,
        "current release version is at least v0.4.38": int(__import__("re").search(r"versionCode\s*=\s*(\d+)", build).group(1)) >= 79 and tuple(map(int, __import__("re").search(r'versionName\s*=\s*"(\d+\.\d+\.\d+)"', build).group(1).split("."))) >= (0, 4, 38),
    }
    for name, passed in checks.items():
        print(("PASS" if passed else "FAIL") + "\t" + name)
    failed = [name for name, passed in checks.items() if not passed]
    if failed:
        raise SystemExit("Failed checks: " + "; ".join(failed))

def run_v0434():
    from pathlib import Path

    ROOT = Path(__file__).resolve().parents[1]
    def read(path):
        return (ROOT / path).read_text(encoding="utf-8")

    settings = read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt")
    managed = read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
    tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
    library = read("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
    updater = read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
    transfer = read("core/src/main/java/com/omniplayer/core/update/UpdateTransferService.kt")
    restore_test = read("magnet/src/test/java/com/omniplayer/magnet/TaskRestorePolicyTest.kt")
    transfer_test = read("core/src/test/java/com/omniplayer/UpdateTransferPolicyTest.kt")
    matrix = read("scripts/build_requirements_workbook.ps1")

    checks = {
        "old default folder names migrate to OmniPlayer": '"OmniPlayerTasks/' in settings and "isLegacyDownloadFolderName" in settings and '"freemangnetplayer"' in settings,
        "download state icon is distinct and colored by state": "Icons.Default.Download" in managed and "Icons.Default.Pause" not in managed and "Color(0xFFE53935)" in managed and "tint = if (isDownloading) Color(0xFFE53935) else Color.Black" in managed,
        "restored task source must match persisted infohash": "PersistedTaskPolicy.validIdentity(id, source)" in tasks and "if (!PersistedTaskPolicy.validIdentity" in tasks,
        "orphaned download rows are removed after restoration": "LibraryStore.pruneOrphanDownloads(c, tasks.keys)" in tasks and "fun pruneOrphanDownloads" in library,
        "release lookup retries transient Wi-Fi/server errors": "for (attempt in 0..2)" in updater and "kotlinx.coroutines.delay(800L shl attempt)" in updater,
        "update package retries and resumes the partial Range download": "attempt >= 5" in transfer and 'setRequestProperty("Range", "bytes=$requestedOffset-")' in transfer,
        "unit and instrumentation tests plus requirement/CI mappings cover all four changes": "legacyDownloadFolderSpellingsAreRecognizedCaseInsensitively" in restore_test and "persistedTaskMustMatchMagnetIdentityAndSupportedScheme" in restore_test and "transientWifiAndServerFailuresAreRetryableButPermanentErrorsAreNot" in transfer_test and "CI-32" in matrix and "CI-35" in matrix,
    }
    for name, passed in checks.items():
        print(("PASS" if passed else "FAIL") + "\t" + name)
    failed = [name for name, passed in checks.items() if not passed]
    if failed:
        raise SystemExit("Failed checks: " + "; ".join(failed))

def run_v0435():
    """Static acceptance checks for startup responsiveness and immediate task deletion in v0.4.37."""
    from pathlib import Path

    ROOT = Path(__file__).resolve().parent.parent


    def read(path: str) -> str:
        return (ROOT / path).read_text(encoding="utf-8")


    application = read("app/src/main/java/com/omniplayer/OmniPlayerApplication.kt")
    main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
    settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
    storage = read("core/src/main/java/com/omniplayer/core/preferences/SettingsStore.kt")
    backup = read("core/src/main/java/com/omniplayer/core/preferences/UserDataBackup.kt")
    tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
    library = read("magnet/src/main/java/com/omniplayer/magnet/library/LibraryStore.kt")
    stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
    instrumentation = read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt")
    magnet_instrumentation = read("magnet/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt")
    matrix = read("scripts/build_requirements_workbook.ps1")
    workflow = read(".github/workflows/library.yml")
    ci_plan = read("scripts/ci_plan.py")

    checks = {
        "large imported-file restore and root migration run on a background storage worker": "omni-storage-maintenance" in application and "backgroundScope.launch" in application and "awaitStorageBootstrap" in application,
        "small preference backup restores before Activity can cache stale values": "UserDataBackup.restorePreferencesIfNeeded(this)" in application and application.index("restorePreferencesIfNeeded") < application.index("backgroundScope.launch"),
        "activity-stop backup no longer copies files on the UI thread": "backgroundScope.launch" in application and "UserDataBackup.snapshot(this@OmniPlayerApplication)" in application,
        "home stays available while storage and task restore run in background": "LaunchedEffect(Unit)" in main and "awaitStorageBootstrap()" in main and "initializeTorrentTasks()" in main and "startupReady = true" in main and "正在准备媒体库" not in main and "BackHandler(enabled = !startupReady)" not in main,
        "root migration serializes duplicate callers and retries when shared-storage access changes": "relocateRootOnce" in storage and "synchronized(failedRootMoves)" in storage and "shared-access=$access" in storage,
        "settings resume performs backup and root migration on IO": "withContext(Dispatchers.IO)" in settings and "UserDataBackup.restoreIfNeeded" in settings,
        "task deletion removes rows immediately and blocks polling from restoring deleting files": "removeTaskDownloads(context, task.id)" in tasks and "deletingFiles = task.deletingFiles + deleting" in tasks and "it.index !in task.deletingFiles" in stored,
        "deleting-file failure clears the pending marker so the task can recover": "task.deletingFiles = task.deletingFiles - deleting" in tasks and "删除失败" in tasks,
        "instrumentation covers repeated player exits, activity recreation, and immediate task row refresh": "repeatedPlayerExitAndHomeRecreationRemainInteractive" in instrumentation and "deletedDownloadIsRemovedBeforeTaskCleanupAndCannotBeRestoredByRefresh" in magnet_instrumentation,
        "requirements and scoped CI plan map the lifecycle and deletion regressions": "CI-36" in matrix and "CI-37" in matrix and "CI-38" in matrix and "CI-39" in matrix and "scripts/verify_feature_contracts.py" in ci_plan and "LifecycleAndTaskDeletionTest" in ci_plan,
        "release version advances": int(__import__("re").search(r"versionCode\s*=\s*(\d+)", read("app/build.gradle.kts")).group(1)) >= 78 and tuple(map(int, __import__("re").search(r'versionName\s*=\s*"(\d+\.\d+\.\d+)"', read("app/build.gradle.kts")).group(1).split("."))) >= (0, 4, 37),
    }

    failed = []
    for name, passed in checks.items():
        print(f"{'PASS' if passed else 'FAIL'} | {name}")
        if not passed:
            failed.append(name)
    if failed:
        raise SystemExit("Failed checks: " + "; ".join(failed))
    print(f"PASS | {len(checks)} v0.4.37 baseline static acceptance checks")

def run_v0437():
    """Static acceptance checks for the v0.4.37 player and task cleanup changes."""
    from pathlib import Path

    ROOT = Path(__file__).resolve().parents[1]

    def read(path: str) -> str:
        return (ROOT / path).read_text(encoding="utf-8")

    main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
    live = read("live/src/main/java/com/omniplayer/live/channels/IptvActivity.kt")
    settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
    managed = read("magnet/src/main/java/com/omniplayer/magnet/library/ManagedLibrary.kt")
    stored = read("magnet/src/main/java/com/omniplayer/magnet/library/StoredVideos.kt")
    tasks = read("magnet/src/main/java/com/omniplayer/magnet/engine/TorrentTasks.kt")
    peer_pool = read("magnet/src/main/java/com/omniplayer/magnet/engine/PeerPool.kt")
    history = read("magnet/src/main/java/com/omniplayer/magnet/library/HistoryStore.kt")
    build = read("app/build.gradle.kts")
    workflow = read(".github/workflows/library.yml")
    test = read("magnet/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt")
    requirements = read("scripts/build_requirements_workbook.ps1")

    version_code = __import__("re").search(r"versionCode\s*=\s*(\d+)", build)
    version_name = __import__("re").search(r'versionName\s*=\s*"(\d+\.\d+\.\d+)"', build)
    checks = {
        "release version remains at or beyond v0.4.37 baseline": bool(version_code and int(version_code.group(1)) >= 78 and version_name and tuple(map(int, version_name.group(1).split("."))) >= (0, 4, 37)),
        "magnet home title is bold and matches live title style": 'Text(if (selectedTab == "搜索结果") "搜索结果" else "磁力播放", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)' in main and 'TopAppBar(' in live and 'title = { Text("电视直播", fontWeight = FontWeight.Bold) }' in live,
        "global settings title is bold and uses titleLarge": 'else -> "设置" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)' in settings,
        "magnet settings action is a gear icon and retains magnet section": 'Icon(Icons.Default.Settings, contentDescription = "磁播设置")' in main and 'putExtra("section", "magnet")' in main,
        "global update remains in software information without duplicate menu shortcut": 'if (section == "menu") TextButton(onClick = { section = "about" })' not in settings and 'section = "about"' in settings and 'updateStatus' in settings,
        "same playback failure is rendered once": 'entry.status.isNotBlank() && entry.status != entry.unplayableReason' in managed and 'if (!compactTask && entry.unplayableReason.isNotBlank()) Text(entry.unplayableReason' in managed,
        "deleting the final selected file escalates to full task cleanup": 'selectedFiles.all { it in indices }' in stored and 'if (deleteData) {' in stored and 'if (removesAllSelectedFiles) TorrentTasks.cancel(task, true)' in stored,
        "full task cleanup removes folder and private torrent metadata": 'folder.deleteRecursively()' in tasks and 'File(context.filesDir, "${task.id}.torrent")' in tasks and 'metadata.delete()' in tasks,
        "full task cleanup removes peer cache and download history": 'PeerPool.remove(context, task.id)' in tasks and 'HistoryStore.removeTaskDownloads(context, task.id)' in tasks and 'remove("peers-$id")' in peer_pool and 'fun removeTaskDownloads' in history,
        "feature instrumentation verifies deleted task row and file cleanup": 'deletedDownloadIsRemovedBeforeTaskCleanupAndCannotBeRestoredByRefresh' in test and 'deletingLastFileRemovesOnlyItsEmptyTaskFolder' in test and 'folder.deleteRecursively()' in test,
        "workbook maps all six changes to dedicated CI groups": all(f"CI-{number}" in requirements for number in range(40, 46)) and all(f"M{number}|" in requirements for number in range(23, 28)) and "G16|产品与通用|设置标题样式|" in requirements,
    }

    for name, passed in checks.items():
        print(("PASS" if passed else "FAIL") + "\t" + name)
    failed = [name for name, passed in checks.items() if not passed]
    if failed:
        raise SystemExit("Failed checks: " + "; ".join(failed))
    print(f"PASS | {len(checks)} v0.4.37 baseline static acceptance checks")

def run_v0438():
    """Static acceptance checks for non-blocking startup media restoration."""
    from pathlib import Path

    ROOT = Path(__file__).resolve().parents[1]

    def read(path: str) -> str:
        return (ROOT / path).read_text(encoding="utf-8")

    main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
    build = read("app/build.gradle.kts")
    tests = read("app/src/androidTest/java/com/omniplayer/LifecycleAndTaskDeletionTest.kt")
    requirements = read("scripts/build_requirements_workbook.ps1")

    checks = {
        "current release is newer than v0.4.38": int(__import__("re").search(r"versionCode\s*=\s*(\d+)", build).group(1)) >= 80 and tuple(map(int, __import__("re").search(r'versionName\s*=\s*"(\d+\.\d+\.\d+)"', build).group(1).split("."))) >= (0, 4, 39),
        "startup no longer displays a restore progress dialog": "正在恢复下载记录和存储目录" not in main and "正在准备媒体库" not in main,
        "startup no longer displays a restore failure dialog": "媒体库准备失败" not in main and "startupError" not in main and "startupRetry" not in main,
        "task restore runs asynchronously after the first UI composition": "LaunchedEffect(Unit)" in main and "awaitStorageBootstrap()" in main and "initializeTorrentTasks()" in main,
        "restore errors are logged and do not block home": 'Log.e("OmniPlayer", "Background media restore failed", error)' in main and "startupReady = true" in main,
        "startup lifecycle regression still verifies home availability": "home storage bootstrap did not complete" in tests and "recreated home storage bootstrap" in tests,
        "missing manually deleted task files have a dedicated startup regression": "missingDownloadedTaskFilesDoNotBlockHomeStartup" in tests and "manually-deleted-$hash" in tests,
        "requirement and CI case map the non-blocking startup behavior": "ID='V20'" in requirements and "功能点='启动恢复不阻塞主页'" in requirements and "测试ID='CI-46'" in requirements,
    }

    for name, passed in checks.items():
        print(("PASS" if passed else "FAIL") + "\t" + name)
    failed = [name for name, passed in checks.items() if not passed]
    if failed:
        raise SystemExit("Failed checks: " + "; ".join(failed))
    print(f"PASS | {len(checks)} v0.4.38 static acceptance checks")

def main() -> int:
    suites = (
        ("v0.4.29", run_v0429),
        ("v0.4.30", run_v0430),
        ("v0.4.34", run_v0434),
        ("v0.4.35", run_v0435),
        ("v0.4.37", run_v0437),
        ("v0.4.38", run_v0438),
    )
    failures = []
    for name, suite in suites:
        try:
            suite()
        except SystemExit as error:
            failures.append(f"{name}: {error}")
    if failures:
        raise SystemExit("Failed suites: " + "; ".join(failures))
    print(f"PASS | {len(suites)} consolidated static-check groups")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
