from pathlib import Path

root = Path(__file__).resolve().parents[1]
workflow = (root / ".github/workflows/user-magnet-acceptance.yml").read_text(encoding="utf-8")
book = (root / "scripts/build_requirements_workbook.ps1").read_text(encoding="utf-8")
checks = {
    "specified hash": "2BBBEE8956892338B47F0284F0C16D0C513092A5" in workflow,
    "instrumented playback test": "UserMagnetAcceptanceTest#suppliedMagnetResolvesAndRendersVideo" in workflow,
    "real peer and first-frame test enabled": "realMagnetAcceptance=true" in workflow,
    "diagnostics uploaded": "actions/upload-artifact@v4" in workflow and "torrent-check.json" in workflow,
    "CI workbook maps case to cloud workflow": "user-magnet-acceptance.yml" in book and "CI-93" in book,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + label)
if not all(checks.values()):
    raise SystemExit("specified-magnet CI workflow is incomplete")
