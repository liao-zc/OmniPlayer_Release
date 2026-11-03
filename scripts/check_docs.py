"""Validate UTF-8 HTML documentation, local links, and current-version alignment."""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EXCLUDED = {".git", ".gradle", "build", "artifacts", ".tmp-verify", "dist", "manual-shots", "release-assets"}
paths = sorted(p for p in ROOT.rglob("*.html") if not any(part in EXCLUDED for part in p.parts))
paths.append(ROOT / "README.md")  # GitHub's index filename; the document body is HTML.
for path in paths:
    data = path.read_bytes()
    text = data.decode("utf-8-sig", errors="strict")
    if b"E-SafeNet" in data[:256] or b"\x00" in data:
        raise RuntimeError(f"Unreadable/encrypted HTML document: {path}")
    if "<html" not in text.lower() or "<body" not in text.lower():
        raise RuntimeError(f"Document is not a complete HTML page: {path}")
    for target in re.findall(r'(?:href|src)=[\"\']([^\"\']+)[\"\']', text, re.I):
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

manifest = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
match = re.search(r'versionName\s*=\s*"([^"]+)"', manifest)
if not match:
    raise RuntimeError("Unable to read app versionName")
version = match.group(1)
for path in (ROOT / "README.md", ROOT / "docs/usage-zh.html", ROOT / "docs/report.html"):
    if version not in path.read_text(encoding="utf-8"):
        raise RuntimeError(f"Current version {version} missing from {path}")
for path in (ROOT / "docs").rglob("*"):
    versioned = re.search(r"v(\d+\.\d+\.\d+)", path.name)
    if versioned and versioned.group(1) != version:
        raise RuntimeError(f"Outdated versioned file remains: {path}")
for path in ROOT.rglob("*.md"):
    if path.name != "README.md" and not any(part in EXCLUDED for part in path.parts):
        raise RuntimeError(f"Markdown document remains; convert it to HTML: {path}")
print(f"Validated {len(paths)} HTML documents and links for OmniPlayer {version}")
