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
transfer_test = read("app/src/androidTest/java/com/omniplayer/UpdateTransferPolicyTest.kt")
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
