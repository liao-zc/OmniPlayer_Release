"""Validate the module-combined requirements and CI workbook."""
from pathlib import Path
from zipfile import ZipFile
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
workbooks = list((ROOT / "docs").glob("*.xlsx"))
assert len(workbooks) == 1, f"Expected one requirements workbook, found {len(workbooks)}"
NS = {"x": "http://schemas.openxmlformats.org/spreadsheetml/2006/main", "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "p": "http://schemas.openxmlformats.org/package/2006/relationships"}
expected = ["关联需求ID", "模块", "功能需求点", "需求验收点", "需求当前点检备注", "测试ID", "测试用例", "测试方法/入口", "测试步骤/检查", "验收标准", "CI执行映射", "测试边界/备注", "最终验收结果", "验收失败原因"]
with ZipFile(workbooks[0]) as archive:
    workbook = ET.fromstring(archive.read("xl/workbook.xml"))
    sheets = workbook.findall("x:sheets/x:sheet", NS)
    names = [sheet.attrib["name"] for sheet in sheets]
    assert len(names) >= 8 and len(names) == len(set(names)), f"Expected unique functional module sheets: {names}"
    assert not any(name.endswith("-需求") or name.endswith("-CI") for name in names), f"Requirements and tests must share each module sheet: {names}"
    rel_root = ET.fromstring(archive.read("xl/_rels/workbook.xml.rels"))
    targets = {rel.attrib["Id"]: "xl/" + rel.attrib["Target"] for rel in rel_root.findall("p:Relationship", NS)}

    def rows(sheet):
        root = ET.fromstring(archive.read(targets[sheet.attrib["{" + NS["r"] + "}id"]]))
        output = []
        for row in root.findall("x:sheetData/x:row", NS):
            output.append(["".join(cell.itertext()) for cell in row.findall("x:c/x:is/x:t", NS)])
        return output

    cases = []
    modules = set()
    requirements = set()
    points_by_requirement = {}
    for sheet in sheets:
        data = rows(sheet)
        assert data and data[0] == expected, f"Incorrect columns in {sheet.attrib['name']}"
        assert len(data) > 1, f"Empty module sheet: {sheet.attrib['name']}"
        for row in data[1:]:
            assert len(row) == len(expected), f"Malformed row in {sheet.attrib['name']}"
            assert row[1] == sheet.attrib["name"], f"Row placed on the wrong module sheet: {row[5]}"
            assert row[5] and row[6] and row[7] and row[9], f"Missing test ID/name/method/acceptance standard: {row[5]}"
            assert row[12], f"Missing acceptance result field: {row[5]}"
            linked = [value for value in row[0].split(",") if value]
            assert linked, f"Test point has no linked requirement: {row[5]}"
            assert all(re.fullmatch(r"(?:[A-Z][0-9]{2})", value) for value in linked), f"Malformed requirement ID: {row[5]}"
            requirements.update(linked)
            modules.add(row[1])
            if row[5].startswith("TC-"):
                assert len(linked) == 1, f"Atomic requirement test point must map to one requirement: {row[5]}"
                points_by_requirement.setdefault(linked[0], []).append(row[3])
            cases.append(row)

    test_ids = [row[5] for row in cases]
    assert len(test_ids) == len(set(test_ids)), "Every CI test point must occupy exactly one row"
    assert len(requirements) >= 60, f"Expected at least 60 requirements, got {len(requirements)}"
    assert len(cases) > len(requirements), "CI test points must outnumber requirements"
    assert len(points_by_requirement) == len(requirements), "Every requirement must have atomic test rows"
    assert all(points for points in points_by_requirement.values()), "A requirement has no mapped test point"
    assert any(row[5].startswith("IT-") for row in cases), "Integration CI cases are missing"
    assert all(row[13] == "" or row[13].strip() for row in cases), "Failure reason must be blank or descriptive"

runner = "\n".join((ROOT / path).read_text(encoding="utf-8") for path in (".github/workflows/library.yml", "scripts/run_android_regressions.sh", "scripts/run_ui_regressions.sh"))
android_tests = "\n".join(path.read_text(encoding="utf-8") for path in (ROOT / "app/src/androidTest").rglob("*.kt"))
for row in cases:
    for script in re.findall(r"scripts/[A-Za-z0-9_.-]+\.(?:py|sh)", row[7]):
        assert (ROOT / script).is_file(), f"Missing script for {row[5]}: {script}"
        assert Path(script).name in runner, f"Script is not executed by CI: {row[5]} -> {script}"
    for name in re.findall(r"\b([A-Z][A-Za-z0-9]+Test)\b", row[7]):
        assert re.search(rf"\bclass\s+{re.escape(name)}\b", android_tests), f"Missing instrumentation test: {row[5]} -> {name}"
print(f"PASS: {len(requirements)} requirements and {len(cases)} unique test points share {len(names)} module sheets")
