"""Create a readable CI report from Android emulator test artifacts."""
import json
import os
from pathlib import Path

root = Path("manual-shots")
root.mkdir(exist_ok=True)
checks = []
for filename, label in (
    ("uninstall-retention-upgrade.log", "Old-version in-place upgrade retention"),
    ("uninstall-retention-reinstall.log", "Uninstall/reinstall retention"),
):
    path = root / filename
    if path.exists():
        text = path.read_text(encoding="utf-8", errors="replace")
        passed = "OK (1 test)" in text and "INSTRUMENTATION_CODE: -1" in text
        checks.append((label, passed, "See " + filename if not passed else "Instrumentation probe completed."))
    else:
        checks.append((label, False, "Missing emulator log: " + filename))

for filename in (
    "library-verification.json", "preferences-verification.json",
    "pagination-verification.json", "recent-requirements-verification.json",
    "task-replay-controls-verification.json",
):
    path = root / filename
    if not path.exists():
        continue
    try:
        rows = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        checks.append((filename, False, "Invalid JSON: " + str(exc)))
        continue
    if isinstance(rows, list):
        checks.extend((row.get("check", filename), bool(row.get("passed")), row.get("reason", "")) for row in rows)

status_rows = []
for filename in ("uninstall-retention-status.tsv", "android-stage-status.tsv", "ui-regression-status.tsv"):
    path = root / filename
    if path.exists():
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            if "\t" in line:
                name, status = line.split("\t", 1)
                status_rows.append((name, status))

passed = sum(ok for _, ok, _ in checks)
failed = len(checks) - passed
lines = [
    "# OmniPlayer CI regression report", "",
    f"Recorded checks: {len(checks)}; passed: {passed}; failed or missing: {failed}.", "",
    "## Android and retention stages", "", "| Stage | Result |", "|---|---|",
]
for name, status in status_rows:
    lines.append(f"| {name} | {'PASS' if status == 'PASS' or status == '0' else 'FAIL: ' + status} |")
if not status_rows:
    lines.append("| CI stage data | NOT RUN |")
lines += ["", "## Individual checks", "", "| Check | Result | Detail |", "|---|---|---|"]
for name, ok, detail in checks:
    lines.append("| " + str(name).replace("|", "/") + " | " + ("PASS" if ok else "FAIL") + " | " + str(detail).replace("|", "/") + " |")
if not checks:
    lines.append("| No checks recorded | NOT RUN | Missing emulator evidence. |")
lines += ["", "A missing stage is not a pass. Review workflow logs and uploaded test artifacts.", ""]
(root / "OmniPlayer-CI-Report.md").write_text("\n".join(lines), encoding="utf-8")
print(root / "OmniPlayer-CI-Report.md")