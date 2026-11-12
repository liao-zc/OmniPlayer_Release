"""Validate the concise, module-based requirements and CI workbook."""
from pathlib import Path
from zipfile import ZipFile
import re
import runpy
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
workbooks = list((ROOT / "docs").glob("*.xlsx"))
assert len(workbooks) == 1, f"Expected one requirements workbook, found {len(workbooks)}"
NS = {"x": "http://schemas.openxmlformats.org/spreadsheetml/2006/main", "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "p": "http://schemas.openxmlformats.org/package/2006/relationships"}
EXPECTED = ["需求ID", "模块", "功能需求点", "需求验收点", "点检备注", "测试ID", "测试用例", "CI测试组", "验收标准", "验收结果", "失败原因"]

with ZipFile(workbooks[0]) as archive:
    workbook = ET.fromstring(archive.read("xl/workbook.xml"))
    sheets = workbook.findall("x:sheets/x:sheet", NS)
    names = [sheet.attrib["name"] for sheet in sheets]
    assert len(names) >= 8 and len(names) == len(set(names)), f"Invalid module sheets: {names}"
    rels = ET.fromstring(archive.read("xl/_rels/workbook.xml.rels"))
    targets = {rel.attrib["Id"]: "xl/" + rel.attrib["Target"] for rel in rels.findall("p:Relationship", NS)}
    all_rows, requirements, points_by_requirement = [], set(), {}
    for sheet in sheets:
        path = targets[sheet.attrib[f"{{{NS['r']}}}id"]]
        root = ET.fromstring(archive.read(path))
        data = [["".join(cell.itertext()) for cell in row.findall("x:c/x:is/x:t", NS)] for row in root.findall("x:sheetData/x:row", NS)]
        assert data and data[0] == EXPECTED, f"Wrong columns in {sheet.attrib['name']}"
        assert len(data) > 1, f"Empty module sheet: {sheet.attrib['name']}"
        for row in data[1:]:
            assert len(row) == len(EXPECTED), f"Malformed row in {sheet.attrib['name']}"
            req_id, module, feature, point, note, test_id, case, ci_groups, acceptance, result, failure = row
            assert module == sheet.attrib["name"], f"Row on wrong module sheet: {test_id}"
            assert re.fullmatch(r"[A-Z][0-9]{2}", req_id), f"Each row must map to one atomic requirement: {test_id}"
            assert test_id.startswith("TC-"), f"Only atomic test rows belong in workbook: {test_id}"
            assert all((feature, point, test_id, case, ci_groups, acceptance, result)), f"Missing core field: {test_id}"
            assert len(feature) <= 48 and len(point) <= 120 and len(case) <= 120, f"Overlong row content: {test_id}"
            assert re.fullmatch(r"CI-[0-9]{2,3}(?:,CI-[0-9]{2,3})*", ci_groups), f"Invalid CI group mapping: {test_id}"
            requirements.add(req_id)
            points_by_requirement.setdefault(req_id, []).append(test_id)
            all_rows.append(row)

ids = [row[5] for row in all_rows]
assert len(ids) == len(set(ids)), "Each test ID must occupy exactly one row"
assert len(requirements) >= 60 and len(all_rows) > len(requirements), "Requirements and atomic test coverage are incomplete"
assert len(points_by_requirement) == len(requirements) and all(points_by_requirement.values()), "A requirement has no atomic test"

source = (ROOT / "scripts/build_requirements_workbook.ps1").read_text(encoding="utf-8-sig")
group_entries = {}
base_tests = re.search(r"\$testsText\s*=\s*@'\s*(.*?)\s*'@", source, re.S)
assert base_tests, "CI test group table is missing"
for line in base_tests.group(1).splitlines():
    fields = line.split("|")
    if len(fields) >= 3 and re.fullmatch(r"CI-[0-9]{2,3}", fields[0]):
        group_entries[fields[0]] = fields[2]
for line in source.splitlines():
    match = re.search(r"测试ID='(CI-[0-9]{2,3})'.*?'入口/测试'='([^']*)'", line)
    if match:
        group_entries[match.group(1)] = match.group(2)
for line in source.splitlines():
    match = re.search(r"Add-CiRow '(CI-[0-9]{2,3})'.*", line)
    if match:
        group_entries[match.group(1)] = line
known_ci = set(group_entries)
assert known_ci, "No CI test groups declared by the workbook generator"
runner = "\n".join((ROOT / path).read_text(encoding="utf-8") for path in ("scripts/run_local_full_ci.ps1", "scripts/ci_plan.py", ".github/workflows/library.yml", ".github/workflows/network-site-acceptance.yml", "scripts/run_android_regressions.sh", "scripts/run_ui_regressions.sh", "scripts/run_user_magnet_acceptance.ps1"))
assert "scripts/ci_plan.py" in runner and "$plan.static_checks" in runner, "CI workflow must dispatch checks through the content-aware planner"
android_tests = "\n".join(path.read_text(encoding="utf-8") for path in ROOT.rglob("*.kt") if "/src/test/" in path.as_posix() or "/src/androidTest/" in path.as_posix())
planner = runpy.run_path(str(ROOT / "scripts/ci_plan.py"))
planner_android_classes = set(planner["SHARED_ANDROID_CLASSES"]).union(
    *(set(class_names) for class_names in planner["ANDROID_CLASSES"].values())
)
android_test_files = {path.stem: path for path in (ROOT / "app/src/androidTest").rglob("*.kt")}
unrouted_android_tests = sorted(set(android_test_files) - planner_android_classes)
assert not unrouted_android_tests, f"Android tests missing from ci_plan.py: {unrouted_android_tests}"
assert set(planner["select_android_classes"]([], ["magnet", "live", "network"], True)) == {
    f"com.omniplayer.{name}" for name in planner_android_classes
}, "Full CI selection must include every registered Android test"
for row in all_rows:
    for group in row[7].split(","):
        assert group in known_ci, f"Unknown CI group {group} in {row[5]}"
        for script in re.findall(r"scripts/[A-Za-z0-9_.-]+\.(?:py|sh|ps1)", group_entries[group]):
            assert (ROOT / script).is_file(), f"Missing CI script for {row[5]}: {script}"
            # Feature checks are selected dynamically from ci_plan.py rather than listed
            # literally in a single workflow file. File existence is checked here; the
            # plan self-test validates feature-to-check dispatch separately.
        for test_name in re.findall(r"\b([A-Z][A-Za-z0-9]+Test)\b", group_entries[group]):
            assert re.search(rf"\bclass\s+{re.escape(test_name)}\b", android_tests), f"Missing instrumentation test: {row[5]} -> {test_name}"
            if test_name in android_test_files:
                assert test_name in planner_android_classes, f"Workbook Android test is not routed by ci_plan.py: {row[5]} -> {test_name}"
assert "集成回归" not in " ".join(row[6] for row in all_rows), "Aggregated integration rows should not be present"
print(f"PASS: {len(requirements)} requirements, {len(all_rows)} atomic test rows, {len(names)} module sheets, {len(known_ci)} CI groups")
