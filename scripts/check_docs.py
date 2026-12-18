"""Validate UTF-8 HTML docs, local links, and version alignment."""
import html
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EXCLUDED = {".git", ".gradle", "build", "artifacts", ".tmp-verify", ".debug_bt", "dist", "manual-shots", "release-assets"}
paths = sorted(p for p in ROOT.rglob("*.html") if not any(part in EXCLUDED for part in p.parts))
for path in paths:
    data = path.read_bytes()
    text = data.decode("utf-8-sig", errors="strict")
    if b"E-SafeNet" in data[:256] or b"\x00" in data:
        raise RuntimeError(f"Unreadable/encrypted HTML document: {path}")
    if re.search(r"\?{2,}", text):
        raise RuntimeError(f"Repeated question marks indicate damaged text: {path}")
    if "<html" not in text.lower() or "<body" not in text.lower():
        raise RuntimeError(f"Document is not a complete HTML page: {path}")
    for target in re.findall(r'(?:href|src)=[\"\']([^\"\']+)[\"\']', text, re.I):
        target = html.unescape(target)
        if not target or "://" in target or target.startswith(("mailto:", "data:", "#")):
            continue
        target = target.split("#", 1)[0].split("?", 1)[0]
        if not target:
            continue
        linked = (path.parent / target).resolve()
        if not linked.is_relative_to(ROOT) or not linked.is_file():
            raise RuntimeError(f"Broken relative link in {path}: {target}")
        if linked.suffix.lower() == ".png" and not linked.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"):
            raise RuntimeError(f"Invalid PNG linked by {path}: {target}")

readme = ROOT / "README.md"
readme_data = readme.read_bytes()
readme_text = readme_data.decode("utf-8-sig", errors="strict")
if b"E-SafeNet" in readme_data[:256] or b"\x00" in readme_data:
    raise RuntimeError(f"Unreadable/encrypted Markdown document: {readme}")
if re.search(r"\?{2,}", readme_text) or "\ufffd" in readme_text:
    raise RuntimeError(f"Damaged Markdown text: {readme}")
markdown_targets = re.findall(r"!?\[[^\]]*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)", readme_text)
markdown_targets.extend(re.findall(r'(?:href|src)=[\"\']([^\"\']+)[\"\']', readme_text, re.I))
for target in markdown_targets:
    target = html.unescape(target).strip("<>")
    if not target or "://" in target or target.startswith(("mailto:", "data:", "#")):
        continue
    target = target.split("#", 1)[0].split("?", 1)[0]
    if not target:
        continue
    linked = (readme.parent / target).resolve()
    if not linked.is_relative_to(ROOT) or not linked.is_file():
        raise RuntimeError(f"Broken relative link in {readme}: {target}")
    if linked.suffix.lower() == ".png" and not linked.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"):
        raise RuntimeError(f"Invalid PNG linked by {readme}: {target}")

manifest = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
match = re.search(r'versionName\s*=\s*"([^\"]+)"', manifest)
if not match:
    raise RuntimeError("Unable to read app versionName")
version = match.group(1)
if version not in readme_text:
    raise RuntimeError(f"Current version {version} is missing from {readme}")
print(f"Validated {len(paths)} HTML documents, README links, and version {version}")
