"""Reject transparent-encryption payloads in Git objects before publishing."""
import os
import re
import subprocess
import sys
from pathlib import Path

raw_paths = subprocess.check_output(["git", "ls-files", "-z"])
paths = [os.fsdecode(path) for path in raw_paths.split(b"\x00") if path]
text_types = (".md", ".html", ".htm", ".kt", ".kts", ".java", ".gradle", ".js", ".css", ".py", ".ps1", ".sh", ".bat", ".xml", ".yml", ".yaml", ".toml", ".txt", ".properties", ".pro", ".json", ".csv")
mojibake_patterns = (
    re.compile("\u951f\u65a4\u62f7|\u70eb\u70eb\u70eb|\u5c6f\u5c6f\u5c6f|\u00ef\u00bf\u00bd"),
    re.compile("(?:\u00c3.|\u00c2.)"),
    re.compile("(?:\u00e4|\u00e5|\u00e6|\u00e7)[\u0080-\u00ff]"),
)
for path in paths:
    indexed = subprocess.check_output(["git", "show", ":" + path])
    committed_result = subprocess.run(["git", "show", "HEAD:" + path], capture_output=True)
    committed = committed_result.stdout if committed_result.returncode == 0 else b""
    if b"E-SafeNet" in indexed[:32] or b"E-SafeNet" in committed[:32]:
        raise RuntimeError("Encrypted Git object: " + path)
    working_path = Path(path)
    data = working_path.read_bytes() if working_path.is_file() else indexed
    if path.endswith(text_types):
        if b"\x00" in data:
            raise RuntimeError("Binary data in text Git object: " + path)
        text = data.decode("utf-8-sig", errors="strict")
        if path.endswith((".md", ".html", ".htm")) and re.search(r"\?{2,}", text):
            raise RuntimeError("Repeated question marks indicate damaged documentation: " + path)
        if "\ufffd" in text:
            raise RuntimeError("Unicode replacement character (garbled text): " + path)
        # Vendored minified libraries can contain legitimate Latin-1-like byte
        # sequences that trigger these language-oriented heuristics. UTF-8 and
        # replacement-character checks above still apply to them.
        if not (path.startswith("movie/src/main/assets/js/lib/") and path.endswith(".min.js")):
            for pattern in mojibake_patterns:
                if pattern.search(text):
                    raise RuntimeError("Likely mojibake in text file: " + path)
    if path.endswith(".png") and not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise RuntimeError("Invalid screenshot Git object: " + path)
print(f"Verified {len(paths)} Git objects: no encrypted payloads; source text is UTF-8")
subprocess.check_call([sys.executable, str(Path(__file__).with_name("verify_feature_boundaries.py"))])
