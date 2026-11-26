#!/usr/bin/env python3
"""Static regression checks for the resumable Android update/install flow."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8")
updater = read("core/src/main/java/com/omniplayer/core/update/AppUpdater.kt")
service = read("core/src/main/java/com/omniplayer/core/update/UpdateTransferService.kt")
policy = read("core/src/main/java/com/omniplayer/core/update/UpdateTransferPolicy.kt")
settings = read("app/src/main/java/com/omniplayer/settings/SettingsActivity.kt")
main = read("app/src/main/java/com/omniplayer/MainActivity.kt")
receiver = read("core/src/main/java/com/omniplayer/core/update/UpdateReceivers.kt")
manifest = read("app/src/main/AndroidManifest.xml") + read("core/src/main/AndroidManifest.xml")
instrumentation = read("app/src/androidTest/java/com/omniplayer/UpdateInstallReconcileTest.kt")
checks = {
    "public static manifests are checked before the REST API": 'MANIFEST_API' in updater and 'MANIFEST_FALLBACK' in updater and updater.index('for (manifestUrl in listOf(MANIFEST_API, MANIFEST_FALLBACK))') < updater.index('for (api in listOf(API, FALLBACK_API))'),
    "legacy REST fallback preserves bounded retry and suspends between attempts": 'code in 400..499 || attempt == 2' in updater and 'private suspend fun fetchReleaseApi' in updater and 'kotlinx.coroutines.delay(800L shl attempt)' in updater and 'runBlocking' not in updater,
    "network errors do not trigger legacy REST requests": 'apiFallbackEligible' in updater and 'error is MissingReleaseManifestException' in updater and 'if (!apiFallbackEligible)' in updater,
    "release results cache for 24 hours and failures honor retry reset": 'CACHE_TTL_MS = 24L * 60 * 60 * 1_000' in updater and 'CHECK_RETRY_UNTIL' in updater and 'API_RATE_LIMIT_UNTIL' in updater and 'X-RateLimit-Reset' in updater and 'putLong(API_RATE_LIMIT_UNTIL, resetAt).remove(CHECK_RETRY_UNTIL)' in updater,
    "automatic check runs every 12 hours and manual check forces refresh": '12L * 60 * 60 * 1_000' in main and 'forceRefresh = true' in settings,
    "manifest selection validates ABI and SHA-256": 'supportedAbis.firstNotNullOfOrNull' in read("core/src/main/java/com/omniplayer/core/update/UpdateManifestParser.kt") and 'UpdateTransferPolicy::isSha256' in read("core/src/main/java/com/omniplayer/core/update/UpdateManifestParser.kt"),
    "range resume uses current partial-file offset": 'val requestedOffset = part.length()' in service and 'setRequestProperty("Range", "bytes=$requestedOffset-")' in service and 'target.name + ".part"' in service,
    "range responses validated before appending": 'UpdateTransferPolicy.plan(code, requestedOffset' in service and 'if (plan.restartFromZero)' in service and 'file.seek(writeOffset)' in service and 'if (writeOffset != plan.writeOffset)' in service,
    "invalid range restarts and HTTP 200 replaces partial data": 'if (statusCode == 200) return ResponsePlan(writeOffset = 0L' in policy and 'start != requestedOffset' in policy and 'restartFromZero = true' in policy,
    "transient HTTP statuses are retryable": 'isRetryableStatus' in policy and 'statusCode == 408' in policy and 'statusCode in 500..599' in policy,
    "network retries are bounded and keep partial data": 'attempt >= 5' in service and 'putLong("update-bytes", part.length())' in service and 'request.disconnect()' in service,
    "APK package version and optional digest are verified": 'validateInstaller(part,' in service and 'info.packageName == packageName' in service and 'info.versionName?.removePrefix("v")' in service and 'MessageDigest.getInstance("SHA-256")' in service and 'UpdateTransferPolicy.isSha256(expectedSha256)' in service,
    "partial retained on pause/failure": 'update-state", "paused"' in updater and 'update-state", "failed"' in service,
    "download completion enters installer flow": 'pending-update-apk' in service and 'ACTION_INSTALL_PACKAGE' in updater,
    "completed package reused": 'if (apk.isFile && apk.length() > 0L' in updater,
    "installed version reconciles and removes stale installer": 'reconcileInstalledUpdate(activity)' in updater and 'compareVersions(installedVersion, targetVersion) < 0' in updater and 'remove("pending-update-apk")' in updater and 'putString("update-state", "installed")' in updater,
    "installed version can be derived from persisted APK filename": r'OmniPlayer-([0-9]+(?:\\.[0-9]+)+)' in updater,
    "already installed package cannot reopen installer": 'compareVersions(installedVersion(context), targetVersion) >= 0' in updater and 'reconcileInstalledUpdate(context)' in updater,
    "package replacement invokes same reconciliation": 'AppUpdater.reconcileInstalledUpdate(context)' in receiver,
    "instrumentation covers installed and newer target versions": 'alreadyInstalledVersionClearsInstallerAndSuppressesRepeatPrompt' in instrumentation and 'newerTargetKeepsReadyInstallerForUserConfirmation' in instrumentation,
    "background relaunch has tap notification fallback": 'UpdateInstallNotice.show(context)' in receiver and 'PendingIntent.getActivity' in receiver,
    "update notification cleared on app launch": 'UpdateInstallNotice.clear(this)' in main,
    "install unknown-source permission handled": 'ACTION_MANAGE_UNKNOWN_APP_SOURCES' in updater,
    "update transfer foreground service declared": '.core.UpdateTransferService' in manifest and 'FOREGROUND_SERVICE_DATA_SYNC' in manifest,
    "installed state hides install prompt": 'if (updateState == "ready")' in settings and 'putString("update-state", "installed")' in updater,
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(f"{'PASS' if ok else 'FAIL'} {name}")
if failed:
    raise SystemExit(f"Update flow checks failed: {', '.join(failed)}")
print(f"Update flow checks passed: {len(checks)}/{len(checks)}")
