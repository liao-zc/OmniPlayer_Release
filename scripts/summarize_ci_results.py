"""Create a readable HTML report from Android emulator test artifacts."""
import html
import json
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
        # Some Android runner versions omit INSTRUMENTATION_CODE from stdout even on JUnit success.
        passed = "OK (1 test)" in text and not any(marker in text for marker in ("FAILURES!!!", "INSTRUMENTATION_CODE: 0", "Process crashed", "AssertionError"))
        checks.append((label, passed, "See " + filename if not passed else "Instrumentation probe completed."))
    else:
        checks.append((label, False, "Missing emulator log: " + filename))

for filename in ("library-verification.json", "preferences-verification.json", "pagination-verification.json", "recent-requirements-verification.json", "task-replay-controls-verification.json"):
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
rows = "".join(f"<tr><td>{html.escape(str(name))}</td><td>{'PASS' if status in ('PASS', '0') else 'FAIL: ' + html.escape(status)}</td></tr>" for name, status in status_rows)
if not rows:
    rows = "<tr><td>CI stage data</td><td>NOT RUN</td></tr>"
individual = "".join(f"<tr><td>{html.escape(str(name))}</td><td>{'PASS' if ok else 'FAIL'}</td><td>{html.escape(str(detail))}</td></tr>" for name, ok, detail in checks)
if not individual:
    individual = "<tr><td colspan='3'>No checks recorded; emulator evidence is missing.</td></tr>"
document = f'''<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>OmniPlayer CI regression report</title><style>body{{font:16px/1.5 system-ui,sans-serif;max-width:1100px;margin:2rem auto;padding:0 1rem;color:#222}}table{{border-collapse:collapse;width:100%;margin:1rem 0}}th,td{{border:1px solid #ccd2d8;padding:.5rem;text-align:left;vertical-align:top}}th{{background:#eef2f5}}</style></head><body><h1>OmniPlayer CI regression report</h1><p>Recorded checks: {len(checks)}; passed: {passed}; failed or missing: {failed}.</p><h2>Android and retention stages</h2><table><thead><tr><th>Stage</th><th>Result</th></tr></thead><tbody>{rows}</tbody></table><h2>Individual checks</h2><table><thead><tr><th>Check</th><th>Result</th><th>Detail</th></tr></thead><tbody>{individual}</tbody></table><p>A missing stage is not a pass. Review workflow logs and uploaded test artifacts.</p></body></html>'''
output = root / "OmniPlayer-CI-Report.html"
output.write_text(document, encoding="utf-8")
print(output)
