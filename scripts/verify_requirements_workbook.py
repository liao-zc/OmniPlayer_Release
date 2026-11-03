"""Validate the module-split requirements workbook and executable CI mappings."""
from pathlib import Path
from zipfile import ZipFile
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
workbooks = list((ROOT / "docs").glob("*.xlsx"))
assert len(workbooks) == 1, f"Expected one requirements workbook, found {len(workbooks)}"
NS = {"x":"http://schemas.openxmlformats.org/spreadsheetml/2006/main", "r":"http://schemas.openxmlformats.org/officeDocument/2006/relationships", "p":"http://schemas.openxmlformats.org/package/2006/relationships"}
with ZipFile(workbooks[0]) as archive:
    workbook = ET.fromstring(archive.read("xl/workbook.xml"))
    sheets = workbook.findall("x:sheets/x:sheet", NS)
    names = [sheet.attrib["name"] for sheet in sheets]
    req_sheets = [sheet for sheet in sheets if sheet.attrib["name"].endswith("-" + "\u9700\u6c42")]
    ci_sheets = [sheet for sheet in sheets if sheet.attrib["name"].endswith("-CI")]
    assert req_sheets and len(req_sheets) == len(ci_sheets), f"Requirement and CI sheets must pair by module: {names}"
    req_stems={sheet.attrib["name"].rsplit("-",1)[0] for sheet in req_sheets}
    ci_stems={sheet.attrib["name"].rsplit("-",1)[0] for sheet in ci_sheets}
    assert req_stems==ci_stems, f"Module worksheet pairs differ: {req_stems} != {ci_stems}"
    assert len(names) == len(set(names)), "Duplicate sheet names"
    rel_root = ET.fromstring(archive.read("xl/_rels/workbook.xml.rels"))
    targets = {rel.attrib["Id"]:"xl/" + rel.attrib["Target"] for rel in rel_root.findall("p:Relationship", NS)}
    def rows(sheet):
        root = ET.fromstring(archive.read(targets[sheet.attrib["{" + NS["r"] + "}id"]]))
        return [["".join(cell.itertext()) for cell in row.findall("x:c/x:is/x:t", NS)] for row in root.findall("x:sheetData/x:row", NS)]
    requirements, cases = [], []
    req_modules, ci_modules = set(), set()
    for sheet in req_sheets:
        data = rows(sheet)
        assert data and data[0][:5] == ["ID", "\u6a21\u5757", "\u529f\u80fd\u70b9", "\u6700\u65b0\u9700\u6c42\u7b80\u8ff0", "\u5173\u8054\u6d4b\u8bd5ID"]
        requirements.extend(data[1:]); req_modules.add(data[1][1] if len(data)>1 else sheet.attrib["name"][:-3])
    for sheet in ci_sheets:
        data = rows(sheet)
        assert data and data[0] == ["\u6d4b\u8bd5ID", "\u5173\u8054\u9700\u6c42ID", "\u6a21\u5757", "\u6d4b\u8bd5\u7528\u4f8b", "\u6d4b\u8bd5\u5165\u53e3", "\u9a8c\u6536\u68c0\u67e5", "CI\u6267\u884c\u7ec4", "\u6267\u884c\u4e0e\u8fb9\u754c"]
        cases.extend(data[1:]); ci_modules.add(data[1][2] if len(data)>1 else sheet.attrib["name"][:-3])
    assert req_modules==ci_modules, f"Module rows differ: {req_modules} != {ci_modules}"
    assert len(req_sheets) == len(ci_sheets) and len(req_sheets) >= 8, f"Expected paired feature sheets, got {names}"
    assert len(requirements) >= 60, f"Expected at least 60 requirement points, got {len(requirements)}"
    assert len(cases) > len(requirements), "CI cases must outnumber requirement points"
    assert len({row[0] for row in requirements}) == len(requirements), "Duplicate requirement IDs"
    assert len({row[0] for row in cases}) == len(cases), "Duplicate CI case IDs"
    case_by_id = {row[0]:row for row in cases}; req_ids={row[0] for row in requirements}
    subpoints=0
    for req in requirements:
        points=[point.strip().rstrip("\u3002 ") for point in re.split(r"[;\uff1b]", req[3]) if point.strip()]
        tc_refs=[value for value in req[4].split(",") if value.startswith("TC-")]
        assert len(tc_refs)==len(points), f"Each subpoint requires its own CI case: {req[0]}"
        assert all(ref in case_by_id for ref in tc_refs), f"Missing subpoint case in {req[0]}"
        assert [case_by_id[ref][5] for ref in tc_refs]==points, f"Subpoint mapping mismatch in {req[0]}"
        assert all(case_by_id[ref][1]==req[0] for ref in tc_refs), f"Incorrect requirement link in {req[0]}"
        assert all(value in case_by_id for value in req[4].split(",") if value), f"Unmapped case reference in {req[0]}"
        subpoints += len(points)
    for case in cases:
        mapped={value for value in case[1].split(",") if value}
        assert mapped and mapped <= req_ids, f"Unmapped test case {case[0]}"
    m18=next(row for row in requirements if row[0]=="M18")
    assert len([ref for ref in m18[4].split(",") if ref.startswith("TC-")])==9, "M18 requires nine independently mapped gesture cases"
    for req in requirements:
        text="\t".join(req)
        assert not re.search(r"(?i)btih:[0-9a-f]{40}", text), "User magnet samples must not enter CI"
runner="\n".join((ROOT/p).read_text(encoding="utf-8") for p in (".github/workflows/library.yml","scripts/run_android_regressions.sh","scripts/run_ui_regressions.sh"))
for case in cases:
    for script in re.findall(r"scripts/[A-Za-z0-9_.-]+\.(?:py|sh)", case[4]):
        assert (ROOT/script).is_file(), f"Missing script for {case[0]}: {script}"
        assert Path(script).name in runner, f"Script is not executed by CI: {case[0]} -> {script}"
android_tests="\n".join(path.read_text(encoding="utf-8") for path in (ROOT/"app/src/androidTest").rglob("*.kt"))
for case in cases:
    for name in re.findall(r"\b([A-Z][A-Za-z0-9]+Test)\b", case[4]):
        assert re.search(rf"\bclass\s+{re.escape(name)}\b", android_tests), f"Missing instrumentation test: {case[0]} -> {name}"
print(f"PASS: {len(requirements)} requirements across {len(req_sheets)} modules; {subpoints} subpoint cases + {len(cases)-subpoints} integration cases across matching CI sheets")