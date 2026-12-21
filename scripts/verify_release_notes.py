#!/usr/bin/env python3
"""Validate UTF-8 Chinese release notes and optionally verify published bodies."""
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path
from write_release_notes import NOTES

BAD_TEXT = re.compile("\\ufffd|\\u951f\\u65a4\\u62f7|\\u70eb\\u70eb\\u70eb|\\u5c6f\\u5c6f\\u5c6f|\\u00ef\\u00bf\\u00bd|(?:\\u00c3.|\\u00c2.)|(?:\\u00e4|\\u00e5|\\u00e6|\\u00e7)[\\u0080-\\u00ff]")

def validate(text: str, label: str) -> None:
    if "\ufffd" in text or BAD_TEXT.search(text):
        raise SystemExit(f"Garbled or mojibake release notes: {label}")
    if any(ord(char) < 32 and char not in "\r\n\t" for char in text):
        raise SystemExit(f"Unexpected control character in release notes: {label}")
    if not any("\u4e00" <= char <= "\u9fff" for char in text):
        raise SystemExit(f"Release notes must be in Chinese: {label}")

def main() -> None:
    for version, notes in NOTES.items():
        validate(notes, f"source version {version}")

    if len(sys.argv) == 1:
        with tempfile.TemporaryDirectory() as temp_dir:
            generated = Path(temp_dir) / "release-notes.txt"
            subprocess.check_call([sys.executable, "scripts/write_release_notes.py", "0.5.28", str(generated)])
            validate(generated.read_bytes().decode("utf-8", errors="strict"), "generated notes")
            unknown = subprocess.run([sys.executable, "scripts/write_release_notes.py", "0.0.0", str(generated)], capture_output=True)
            if unknown.returncode == 0:
                raise SystemExit("Unknown versions must not publish fallback English notes.")
        print("Release note generation and UTF-8 validation passed.")
        return
    if len(sys.argv) not in (2, 5):
        raise SystemExit("usage: verify_release_notes.py FILE [--publish VERSION REPOSITORY]")
    path = Path(sys.argv[1])
    local = path.read_bytes().decode("utf-8", errors="strict")
    validate(local, str(path))
    if len(sys.argv) == 5:
        if sys.argv[2] != "--publish":
            raise SystemExit("expected --publish")
        version, repository = sys.argv[3], sys.argv[4]
        raw = subprocess.check_output(["gh", "api", f"repos/{repository}/releases/tags/v{version}"])
        release = json.loads(raw)
        body = release.get("body", "")
        if body != local:
            with tempfile.TemporaryDirectory() as temp_dir:
                payload_path = Path(temp_dir) / "release-body.json"
                payload_path.write_text(json.dumps({"body": local}, ensure_ascii=False), encoding="utf-8", newline="")
                patched = subprocess.check_output(["gh", "api", f"repos/{repository}/releases/{release['id']}", "--method", "PATCH", "--input", str(payload_path)])
                body = json.loads(patched).get("body", "")
        validate(body, f"{repository} v{version}")
        if body != local:
            raise SystemExit(f"Published release notes do not match UTF-8 source: {repository} v{version}")
    print("Release notes are valid UTF-8 Chinese text.")

if __name__ == "__main__":
    main()
