"""Build a standalone HTML report with local images embedded."""
import argparse
import base64
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser()
parser.add_argument("--output", default=str(ROOT / "dist/OmniPlayer-usage-report.html"))
parser.add_argument("--source", default="docs/usage-zh.html")
args = parser.parse_args()
source = (ROOT / args.source).resolve()
html = source.read_text(encoding="utf-8")

def embed(match):
    value = match.group(1)
    if value.startswith(("https:", "http:", "data:")):
        return match.group(0)
    target = (source.parent / value).resolve()
    if not target.is_relative_to(ROOT) or not target.is_file():
        raise RuntimeError(f"Missing report image: {target}")
    return 'src="data:image/png;base64,' + base64.b64encode(target.read_bytes()).decode("ascii") + '"'

html = re.sub(r'src="([^\"]+\.png)"', embed, html)
output = Path(args.output)
output.parent.mkdir(parents=True, exist_ok=True)
output.write_text(html, encoding="utf-8")
print(f"Standalone HTML report: {output} ({output.stat().st_size} bytes)")
