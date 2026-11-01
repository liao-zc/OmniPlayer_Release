# Local fixes: player controls, rotation, updater, and magnet settings

This report records the reviewed local edits and the v0.4.2 result. Release v0.4.2 completed full CI and API 35 UI regression (run 41261484056); additional focused interactive checks are being added for v0.4.3.

## Review of pre-existing local edits

| File/change | Review | Decision |
|---|---|---|
| `TorrentFileDataSource.kt`: treat a libtorrent 2.1 verified piece as readable without waiting for the old cache-flush event | Reasonable for the pinned 2.1 engine and avoids waiting for a callback that may not be emitted by this backend. The direct file read still fails explicitly if the bytes are not present. Needs device/fixture regression before calling it proven. | Keep, with the regression status below. |
| `TorrentFileDataSource.kt`: prefetch the current piece plus four following pieces | Can reduce stalls for high bitrate streams, but larger deadlines can compete with other tasks and speculative network traffic. The stream's active piece remains highest priority. | Keep the four-piece window for now; regression must track time to first frame, rebuffering, and unrelated task progress. |
| `PlayerActivity.kt`: increase startup and maximum buffers to 1s / 5s / 60s | Provides more headroom after startup; it does not increase peer throughput and may increase startup latency or memory use. | Keep, but do not describe as a bandwidth fix. Measure on device. |
| `PlayerActivity.kt`: use saved media duration when the current player reports an unknown duration | The fallback is useful, but reading/parsing it every 500 ms was unnecessary work on the UI thread. | Keep the fallback and cache metadata by active resource; persist new duration/size from player callbacks. |
| `TorrentTasks.kt`: wording-only edit | No behavior change. | Keep. |

## Requested issues and source-level checks

| # | Requirement | Implementation/check | Result |
|---:|---|---|---|
| 1 | Controls and time bar remain usable after entering and leaving full screen | Avoid resetting overlay visibility on every AndroidView update; stale view release is identity-guarded; configuration refresh updates time and controls. | Source fix implemented. Device/emulator rotation and seek interaction still need CI/device execution. |
| 2 | Home layout remains usable after screen rotation | Save selected destination across Activity recreation; show home feature cards side-by-side in landscape. | Source fix implemented. Emulator screenshot/layout validation pending. |
| 3 | Update launches the installer, relaunches app after replacement, and removes the downloaded APK only after a matching update succeeds | Explicit `ACTION_INSTALL_PACKAGE` intent with URI read access; package-replaced receiver matches the installed version, deletes that update APK, and attempts to launch the app. Android still requires the user to confirm installation. | Source fix implemented. End-to-end install cannot be claimed until tested on Android. |
| 4 | Magnet settings contain magnet settings only | Magnet module toolbar opens `section=magnet`; home settings navigation continues to open the global menu. | Source fix implemented. |

## Validation

- `scripts/verify_current_turn.py` adds source checks for these four requirements and the reviewed performance hazards.
- The full-audit and Android regression workflows now run this verifier.
- Local Android build and emulator checks were unavailable in this environment because Java/Gradle and Android SDK environment variables are not configured. No APK was compiled locally. The verified v0.4.2 ARM64 Release APK was downloaded to `dist/`; v0.4.3 build and release remain pending the expanded regression.
- The user-provided screenshot reference was not available as a readable file in the workspace during this pass. The full-screen diagnosis is based on the player view lifecycle and Compose update code.
