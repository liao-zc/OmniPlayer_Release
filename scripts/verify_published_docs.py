"""Verify committed HTML document bytes on GitHub after a release."""
import base64
import json
import subprocess
import time


def gh(*args):
    for attempt in range(5):
        result = subprocess.run(["gh", *args], capture_output=True)
        if result.returncode == 0:
            return result.stdout
        time.sleep(2 ** attempt)
    raise RuntimeError(result.stderr.decode("utf-8", errors="replace"))

repo = "liao-zc/OmniPlayer"
for path in ["README.md", "docs/usage-zh.html", "docs/report.html", "docs/architecture.html"]:
    committed = subprocess.check_output(["git", "show", "HEAD:" + path])
    remote = json.loads(gh("api", f"repos/{repo}/contents/{path}"))
    raw = base64.b64decode(remote["content"])
    if raw != committed:
        raise AssertionError(f"GitHub content differs from committed HTML: {path}")
    text = raw.decode("utf-8")
    if "<html" not in text.lower() or "<body" not in text.lower() or "E-SafeNet" in text or "\x00" in text:
        raise AssertionError(f"Invalid published HTML: {path}")
    print("GitHub HTML bytes verified:", path, len(raw))
