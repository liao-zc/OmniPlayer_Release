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
for row in requirement_rows[1:]:
    references = {item.strip() for item in row[4].split(",")}
    assert references and references <= test_ids, f"Unmapped requirement: {row[0]} -> {references - test_ids}"
    cases = [test_by_id[case_id] for case_id in references if case_id.startswith("TC-")]
    assert len(cases) == 1, f"Requirement must have exactly one individual test case: {row[0]}"
    assert cases[0][1] == row[0], f"One-to-one case points to the wrong requirement: {row[0]} -> {cases[0][1]}"
    direct_cases.extend(case[0] for case in cases)
for row in test_rows[1:]:
    linked_requirements = {item.strip() for item in row[1].split(",")}
    assert linked_requirements and linked_requirements <= set(req_ids), f"Unmapped test case: {row[0]}"
assert len(direct_cases) == len(req_ids) and len(set(direct_cases)) == len(req_ids), (
    "Individual test cases must map one-to-one to all requirements"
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
print(f"PASS workbook: {len(req_ids)} requirement points, {len(test_ids)} test cases, one-to-one mapping plus integration coverage")
