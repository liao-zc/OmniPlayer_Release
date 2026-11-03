"""Validate the Excel requirements and CI test matrix without external packages."""
from pathlib import Path
from zipfile import ZipFile
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
workbooks = list((ROOT / "docs").glob("*.xlsx"))
assert len(workbooks) == 1, f"Expected one requirements workbook, found {len(workbooks)}"
WORKBOOK = workbooks[0]
NS = {
    "x": "http://schemas.openxmlformats.org/spreadsheetml/2006/main",
    "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
    "p": "http://schemas.openxmlformats.org/package/2006/relationships",
}

with ZipFile(WORKBOOK) as archive:
    names = set(archive.namelist())
    assert "xl/workbook.xml" in names
    workbook = ET.fromstring(archive.read("xl/workbook.xml"))
    sheets = workbook.findall("x:sheets/x:sheet", NS)
    assert len(sheets) == 2
    assert [sheet.attrib["name"] for sheet in sheets] == ["\u9700\u6c42\u6e05\u5355", "CI\u6d4b\u8bd5\u96c6"]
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

assert len(requirement_rows) >= 60, f"Expected at least 60 requirements, got {len(requirement_rows) - 1}"
assert len(test_rows) - 1 > len(requirement_rows) - 1, "CI cases must outnumber requirement points"
req_header, test_header = requirement_rows[0], test_rows[0]
assert req_header[:5] == ["ID", "\u6a21\u5757", "\u529f\u80fd\u70b9", "\u6700\u65b0\u9700\u6c42\u7b80\u8ff0", "\u5173\u8054\u6d4b\u8bd5ID"]
assert test_header == ["\u6d4b\u8bd5ID", "\u5173\u8054\u9700\u6c42ID", "\u6a21\u5757", "\u6d4b\u8bd5\u7528\u4f8b", "\u6d4b\u8bd5\u5165\u53e3", "\u9a8c\u6536\u68c0\u67e5", "CI\u6267\u884c\u7ec4", "\u6267\u884c\u4e0e\u8fb9\u754c"]
test_ids = {row[0] for row in test_rows[1:]}
req_ids = [row[0] for row in requirement_rows[1:]]
assert len(req_ids) == len(set(req_ids)), "Duplicate requirement IDs"
assert len(test_ids) == len(test_rows) - 1, "Duplicate CI test IDs"
test_by_id = {row[0]: row for row in test_rows[1:]}
all_cases = []
subpoint_total = 0
for index, row in enumerate(requirement_rows[1:], start=1):
    references = {item.strip() for item in row[4].split(",") if item.strip()}
    assert references and references <= test_ids, f"Unmapped requirement {row[0]}: {references - test_ids}"
    cases = [test_by_id[item.strip()] for item in row[4].split(",") if item.strip().startswith("TC-")]
    points = [point.strip().rstrip("\u3002 ") for point in re.split(r"[;\uff1b]", row[3]) if point.strip()]
    base_id = f"TC-{index:03d}"
    expected = [f"{base_id}.{part}" for part in range(1, len(points) + 1)] if len(points) > 1 else [base_id]
    assert [case[0] for case in cases] == expected, f"Subpoint IDs do not cover {row[0]}"
    assert [case[5] for case in cases] == points, f"Acceptance checks do not cover each subpoint of {row[0]}"
    assert all(case[1] == row[0] for case in cases), f"Wrong requirement mapping in {row[0]}"
    all_cases.extend(case[0] for case in cases)
    subpoint_total += len(points)
for row in test_rows[1:]:
    mapped = {item.strip() for item in row[1].split(",") if item.strip()}
    assert mapped and mapped <= set(req_ids), f"Unmapped case {row[0]}: {mapped - set(req_ids)}"
assert len(all_cases) == subpoint_total and len(set(all_cases)) == subpoint_total, "Each subpoint needs a unique CI case"
by_id = {row[0]: row for row in requirement_rows[1:]}
assert [item for item in by_id["M08"][4].split(",") if item.startswith("TC-")] == ["TC-043.1", "TC-043.2", "TC-043.3", "TC-043.4"]
m18_index = req_ids.index("M18") + 1
m18_cases = [item for item in by_id["M18"][4].split(",") if item.startswith("TC-")]
assert m18_cases == [f"TC-{m18_index:03d}.{part}" for part in range(1, 8)], "M18 needs seven distinct gesture cases"
assert all("FullscreenPlaybackGestureTest" in test_by_id[item][4] for item in m18_cases)

runner_text = "\n".join((ROOT / path).read_text(encoding="utf-8") for path in (
    ".github/workflows/library.yml", "scripts/run_android_regressions.sh", "scripts/run_ui_regressions.sh"))
for row in test_rows[1:]:
    for script in re.findall(r"scripts/[A-Za-z0-9_.-]+\.(?:py|sh)", row[4]):
        assert (ROOT / script).is_file(), f"Missing script for {row[0]}: {script}"
        assert Path(script).name in runner_text, f"Script is not invoked by CI: {row[0]} -> {script}"
android_tests = "\n".join(path.read_text(encoding="utf-8") for path in (ROOT / "app/src/androidTest").rglob("*.kt"))
for row in test_rows[1:]:
    for name in re.findall(r"\b([A-Z][A-Za-z0-9]+Test)\b", row[4]):
        assert re.search(rf"\bclass\s+{re.escape(name)}\b", android_tests), f"Missing instrumentation class: {row[0]} -> {name}"
content = "\n".join("\t".join(row) for row in requirement_rows + test_rows)
assert not re.search(r"(?i)btih:[0-9a-f]{40}", content), "User magnet samples must not enter this CI matrix"
print(f"PASS: {len(req_ids)} requirements, {subpoint_total} individual subpoint tests, {len(test_ids) - subpoint_total} integration tests")