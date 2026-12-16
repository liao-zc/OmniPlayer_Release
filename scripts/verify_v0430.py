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
search = read("app/src/main/assets/magnet-search.js")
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
(ROOT / "manual-shots").mkdir(exist_ok=True)
failed = [name for name, passed in checks.items() if not passed]
if failed:
    raise SystemExit("Failed checks: " + "; ".join(failed))

