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
