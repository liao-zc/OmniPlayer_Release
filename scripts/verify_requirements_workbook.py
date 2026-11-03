"""Validate the versioned Excel requirement/CI matrix without third-party packages."""
from pathlib import Path
from zipfile import ZipFile
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
WORKBOOK = ROOT / "docs" / "需求清单与CI测试集.xlsx"
NS = {
    "x": "http://schemas.openxmlformats.org/spreadsheetml/2006/main",
    "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
    "p": "http://schemas.openxmlformats.org/package/2006/relationships",
}

with ZipFile(WORKBOOK) as archive:
    names = set(archive.namelist())
    assert "xl/workbook.xml" in names and "xl/worksheets/sheet1.xml" in names and "xl/worksheets/sheet2.xml" in names
    workbook = ET.fromstring(archive.read("xl/workbook.xml"))
    sheets = workbook.findall("x:sheets/x:sheet", NS)
    assert [sheet.attrib["name"] for sheet in sheets] == ["需求清单", "CI测试集"]
    rel_root = ET.fromstring(archive.read("xl/_rels/workbook.xml.rels"))
    targets = {rel.attrib["Id"]: "xl/" + rel.attrib["Target"] for rel in rel_root.findall("p:Relationship", NS)}

    def rows(sheet):
        root = ET.fromstring(archive.read(sheet))
        result = []
        for row in root.findall("x:sheetData/x:row", NS):
            result.append(["".join(cell.itertext()) for cell in row.findall("x:c/x:is/x:t", NS)])
        return result

    requirement_rows = rows(targets[sheets[0].attrib[f"{{{NS['r']}}}id"]])
    test_rows = rows(targets[sheets[1].attrib[f"{{{NS['r']}}}id"]])

assert len(requirement_rows) >= 60, f"Expected a concise but complete requirement inventory, got {len(requirement_rows) - 1} rows"
assert len(test_rows) - 1 > len(requirement_rows) - 1, (
    f"Test cases must outnumber requirement points: {len(test_rows) - 1} tests vs {len(requirement_rows) - 1} requirements"
)
req_header, test_header = requirement_rows[0], test_rows[0]
assert req_header[:5] == ["ID", "模块", "功能点", "最新需求简述", "关联测试ID"]
assert test_header == ["测试ID", "关联需求ID", "模块", "测试用例", "测试入口", "验收检查", "CI执行组", "执行与边界"]
test_ids = {row[0] for row in test_rows[1:]}
req_ids = [row[0] for row in requirement_rows[1:]]
assert len(req_ids) == len(set(req_ids)), "Duplicate requirement IDs"
assert len(test_ids) == len(test_rows) - 1, "Duplicate CI test IDs"
test_by_id = {row[0]: row for row in test_rows[1:]}
direct_cases = []
for requirement_index, row in enumerate(requirement_rows[1:], start=1):
    references = {item.strip() for item in row[4].split(",")}
    assert references and references <= test_ids, f"Unmapped requirement: {row[0]} -> {references - test_ids}"
    cases = [test_by_id[case_id] for case_id in row[4].split(",") if case_id.startswith("TC-")]
    expected_points = [part.strip().removesuffix("。").strip() for part in row[3].split("；") if part.strip()]
    base_id = f"TC-{requirement_index:03d}"
    expected_ids = [f"{base_id}.{index}" for index in range(1, len(expected_points) + 1)] if len(expected_points) > 1 else [base_id]
    assert [case[0] for case in cases] == expected_ids, f"Requirement subpoints are not individually tested: {row[0]}"
    assert [case[5] for case in cases] == expected_points, f"Acceptance checks do not cover each subpoint: {row[0]}"
    assert all(case[1] == row[0] for case in cases), f"Test subpoint maps to the wrong requirement: {row[0]}"
    direct_cases.extend(case[0] for case in cases)
for row in test_rows[1:]:
    linked_requirements = {item.strip() for item in row[1].split(",")}
    assert linked_requirements and linked_requirements <= set(req_ids), f"Unmapped test case: {row[0]}"
expected_total = sum(len(row[3].split("；")) for row in requirement_rows[1:])
assert len(direct_cases) == expected_total and len(set(direct_cases)) == expected_total, (
    "Every semicolon-separated requirement subpoint must have its own unique test case"
)
by_requirement_id = {row[0]: row for row in requirement_rows[1:]}
assert [test_id for test_id in by_requirement_id["M08"][4].split(",") if test_id.startswith("TC-")] == [
    "TC-043.1", "TC-043.2", "TC-043.3", "TC-043.4"
], "M08 fullscreen/rotation must retain four separately numbered checks"
m18_index = req_ids.index("M18") + 1
m18_ids = [test_id for test_id in by_requirement_id["M18"][4].split(",") if test_id.startswith("TC-")]
assert m18_ids == [f"TC-{m18_index:03d}.{index}" for index in range(1, 8)], (
    "M18 must have seven separately numbered swipe/tap/boundary checks"
)
assert all("FullscreenPlaybackGestureTest" in test_by_id[test_id][4] for test_id in m18_ids), (
    "Every M18 gesture case must point to its instrumentation suite"
)

# Every script named in the workbook must exist and be called by a workflow or
# by one of the regression runners. This catches stale test names in the matrix.
runner_text = "\n".join(
    (ROOT / path).read_text(encoding="utf-8")
    for path in (
        ".github/workflows/library.yml",
        "scripts/run_android_regressions.sh",
        "scripts/run_ui_regressions.sh",
    )
)
for row in test_rows[1:]:
    for script in re.findall(r"scripts/[A-Za-z0-9_.-]+\.(?:py|sh)", row[4]):
        assert (ROOT / script).is_file(), f"CI matrix points to missing script: {row[0]} -> {script}"
        assert Path(script).name in runner_text, f"CI matrix script is not invoked by a CI runner: {row[0]} -> {script}"

android_tests = "\n".join(
    path.read_text(encoding="utf-8")
    for path in (ROOT / "app/src/androidTest").rglob("*.kt")
)
for row in test_rows[1:]:
    for test_class in re.findall(r"\b([A-Z][A-Za-z0-9]+Test)\b", row[4]):
        assert re.search(rf"\bclass\s+{re.escape(test_class)}\b", android_tests), (
            f"CI matrix points to missing instrumentation test: {row[0]} -> {test_class}"
        )

all_text = "\n".join("\t".join(row) for row in requirement_rows + test_rows)
assert not re.search(r"(?i)btih:[0-9a-f]{40}", all_text), "User-provided magnet samples must not enter this test matrix"
print(f"PASS workbook: {len(req_ids)} requirement points, {expected_total} individual subpoint cases, {len(test_ids) - expected_total} integration cases")
