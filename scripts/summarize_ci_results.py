'''Create an evidence-based HTML report from the current emulator run.'''
import html
import json
import os
from pathlib import Path
import xml.etree.ElementTree as ET

root = Path('manual-shots')
root.mkdir(exist_ok=True)
checks = []
for filename in ('pagination-verification.json', 'recent-requirements-verification.json', 'task-replay-controls-verification.json', 'dobt-subtitle-search.json'):
    path = root / filename
    if not path.exists():
        continue
    try:
        data = json.loads(path.read_text(encoding='utf-8'))
    except Exception as exc:
        checks.append((filename, False, 'Invalid JSON: ' + str(exc)))
        continue
    if isinstance(data, list):
        checks.extend((row.get('check', filename), bool(row.get('passed')), row.get('reason', '')) for row in data)
    elif isinstance(data, dict) and 'passed' in data:
        checks.append((filename, bool(data['passed']), data.get('reason', '')))

scheduled_groups = [group for group in os.environ.get('OMNI_CI_RUN_GROUPS', '').split(',') if group]
result_files = sorted(Path('app/build/outputs/androidTest-results/connected').rglob('*.xml')) if scheduled_groups else []
if result_files:
    for result_file in result_files:
        suite = ET.parse(result_file).getroot()
        total = int(suite.attrib.get('tests', '0'))
        failures = int(suite.attrib.get('failures', '0')) + int(suite.attrib.get('errors', '0'))
        skipped = int(suite.attrib.get('skipped', '0'))
        checks.append(('Android instrumentation', failures == 0, f'{total} cases; {failures} failed; {skipped} skipped.'))
        for case in suite.findall('.//testcase'):
            failure = case.find('failure')
            if failure is None:
                failure = case.find('error')
            if failure is not None:
                checks.append((f"{case.attrib.get('classname', '')}.{case.attrib.get('name', '')}", False, (failure.text or 'Assertion failed')[:1200]))
else:
    run_groups = scheduled_groups
    reused_groups = [group for group in os.environ.get('OMNI_CI_REUSED_GROUPS', '').split(',') if group]
    if not run_groups and reused_groups:
        checks.extend((f'{group} Android instrumentation', True, 'Unchanged successful fingerprint reused.') for group in reused_groups)
    elif run_groups:
        checks.append(('Android instrumentation', False, 'No connected-test XML result was found for: ' + ', '.join(run_groups)))

status_rows = []
for filename in (('android-stage-status.tsv', 'ui-regression-status.tsv') if scheduled_groups else ()):
    path = root / filename
    if path.exists():
        for line in path.read_text(encoding='utf-8', errors='replace').splitlines():
            if '\t' in line:
                name, status = line.split('\t', 1)
                status_rows.append((name, status))

passed = sum(ok for _, ok, _ in checks)
failed = len(checks) - passed
rows = ''.join(f"<tr><td>{html.escape(str(name))}</td><td>{'PASS' if status in ('PASS', '0') else 'FAIL: ' + html.escape(status)}</td></tr>" for name, status in status_rows)
if not rows:
    rows = '<tr><td>CI stage data</td><td>NOT RUN</td></tr>'
individual = ''.join(f"<tr><td>{html.escape(str(name))}</td><td>{'PASS' if ok else 'FAIL'}</td><td>{html.escape(str(detail))}</td></tr>" for name, ok, detail in checks)
if not individual:
    individual = "<tr><td colspan='3'>No checks recorded.</td></tr>"
document = f'''<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>OmniPlayer CI Report</title><style>body{{font:16px/1.5 system-ui,sans-serif;max-width:1100px;margin:2rem auto;padding:0 1rem;color:#222}}table{{border-collapse:collapse;width:100%;margin:1rem 0}}th,td{{border:1px solid #ccd2d8;padding:.5rem;text-align:left;vertical-align:top}}th{{background:#eef2f5}}</style></head><body><h1>OmniPlayer CI Report</h1><p>Checks: {len(checks)}; passed: {passed}; failed or missing: {failed}.</p><h2>Android and UI stages</h2><table><thead><tr><th>Stage</th><th>Result</th></tr></thead><tbody>{rows}</tbody></table><h2>Individual checks</h2><table><thead><tr><th>Check</th><th>Result</th><th>Detail</th></tr></thead><tbody>{individual}</tbody></table><p>A missing stage is not a pass. See the corresponding Gradle and emulator artifacts.</p></body></html>'''
(root / 'OmniPlayer-CI-Report.html').write_text(document, encoding='utf-8')
print(root / 'OmniPlayer-CI-Report.html')
