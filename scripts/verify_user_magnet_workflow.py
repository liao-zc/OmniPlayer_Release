from pathlib import Path

root = Path(__file__).resolve().parents[1]
workflow = (root / ".github/workflows/user-magnet-acceptance.yml").read_text(encoding="utf-8")
cloud_runner = (root / "scripts/run_user_magnet_cloud_acceptance.sh").read_text(encoding="utf-8")
local_runner = (root / "scripts/run_user_magnet_acceptance.ps1").read_text(encoding="utf-8")
book = (root / "scripts/build_requirements_workbook.ps1").read_text(encoding="utf-8")
policy = (root / "magnet/src/main/java/com/omniplayer/magnet/player/CachePlaybackPolicy.kt").read_text(encoding="utf-8")
player = (root / "magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt").read_text(encoding="utf-8")
tests = (root / "magnet/src/test/java/com/omniplayer/magnet/CachePlaybackPolicyTest.kt").read_text(encoding="utf-8")
summary = (root / "scripts/summarize_user_magnet_state.py").read_text(encoding="utf-8")
vlc = (root / "magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt").read_text(encoding="utf-8")
surface = (root / "magnet/src/main/res/layout/player_surface.xml").read_text(encoding="utf-8")
acceptance = (root / "magnet/src/androidTest/java/com/omniplayer/UserMagnetAcceptanceTest.kt").read_text(encoding="utf-8")
local_avi_test = (root / "app/src/androidTest/java/com/omniplayer/CloudAviPlaybackTest.kt").read_text(encoding="utf-8")
checks = {
    "specified hash": "2BBBEE8956892338B47F0284F0C16D0C513092A5" in workflow,
    "instrumented playback test": "UserMagnetAcceptanceTest#suppliedMagnetResolvesAndRendersVideo" in cloud_runner,
    "real AVI acceptance can require complete end-to-end playback locally": "requireFullPlayback" in acceptance and "duration - position in 0L..1_500L" in acceptance and "RequireFullPlayback" in local_runner,
    "real peer and first-frame test enabled": "realMagnetAcceptance=true" in cloud_runner,
    "diagnostics retained in the job summary": "torrent-check.json" in cloud_runner and "summarize_user_magnet_state.py" in cloud_runner,
    "failed real playback includes filtered LibVLC decoder logs": "--verbose=2" in vlc and "logcat.txt" in cloud_runner and "Filtered decoder and video-output logcat" in summary,
    "cloud job preserves acceptance failure JSON even if the emulator exits before adb dump": "tee manual-shots/user-magnet/instrumentation.log" in cloud_runner and "instrumentation.log" in cloud_runner and "for line in content.splitlines()" in summary and "path.write_text(json.dumps(state" in summary,
    "cloud diagnostics probes the selected AVI and retains a one-day artifact for local verification": "Ensure FFmpeg media probe is available" in workflow and "ffprobe -v error -select_streams v:0" in cloud_runner and "acceptance-candidate.avi" in acceptance and "diagnosticFile" in cloud_runner and "stateFile.writeText(last.toString())" in acceptance and "rm -f /tmp/omniplayer-acceptance.avi" in cloud_runner and 'run-as com.OmniPlayer rm -f' in cloud_runner and "actions/upload-artifact@v4" in workflow and "retention-days: 1" in workflow and "sha256sum" in cloud_runner,
    "failed playback test still exports its AVI before emulator teardown": "script: bash scripts/run_user_magnet_cloud_acceptance.sh" in workflow and 'result=${PIPESTATUS[0]}' in cloud_runner and "avi-export-error.txt" in cloud_runner,
    "local cloud AVI replay requires a rendered frame and advancing position": "diagnosticAviPath" in local_avi_test and "onRenderedFirstFrame" in local_avi_test and "videoSize.height > 0" in local_avi_test and "currentPosition >= initialPosition + 3_000L" in local_avi_test,
    "released LibVLC state retains selected video codec, dimensions, and Vout events": all(field in vlc for field in ("vlcCurrentVideoTrack", "vlcMediaTracks", "vlcVoutEventCount")) and "lastVlcDebug = it.debugInfo()" in player and "lastVlcDebug)" in player,
    "LibVLC keeps a stable TextureView across fullscreen changes": 'app:surface_type="texture_view"' in surface and "is TextureView -> {" in vlc and "decoder.vlcVout.setVideoView(videoOutput)" in vlc and "refreshTextureOutput" not in vlc and "refreshFullscreenVideoOutput" not in player,
    "LibVLC receives each video output size without detaching and uses the visible frame geometry": "observeVideoOutputSize(videoOutput)" in vlc and "decoder.vlcVout.setWindowSize(width, height)" in vlc and "visibleWidth" in vlc and "visibleHeight" in vlc and "VlcVideoGeometry.toMedia3VideoSize" in vlc,
    "job summary includes selected torrent file and LibVLC track diagnostics": all(field in summary for field in ("Selected torrent file", "playerDebug", "selected_index")),
    "summary reports peer, payload, decoder, dimensions and playback position": all(field in summary for field in ("peers", "downloaded", "decoder", "videoHeight", "position", "playerError")),
    "CI workbook maps case to cloud workflow": "user-magnet-acceptance.yml" in book and "CI-93" in book,
    "failed streaming playback retries from a verified complete local file once": "retryFailedStreamFromLocalFile" in policy and "completeLocalCopyExists = completeLocalCopy" in player and "failedStreamRetriesOnlyOnceFromCompleteLocalCopy" in tests,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + label)
if not all(checks.values()):
    raise SystemExit("specified-magnet CI workflow is incomplete")
