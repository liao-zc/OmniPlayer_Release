#!/usr/bin/env python3
"""Exercise update-manifest generation using temporary release inputs."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")

with tempfile.TemporaryDirectory() as temporary:
    directory = Path(temporary)
    notes = directory / "notes.txt"
    sums = directory / "SHA256SUMS"
    output = directory / "update-manifest.json"
    sizes = directory / "APK-SIZES.txt"
    notes.write_text("更新器优化说明", encoding="utf-8")
    sums.write_text("".join(f"{str(index) * 64}  OmniPlayer-0.5.72-{abi}.apk\n" for index, abi in enumerate(ABIS, 1)), encoding="utf-8")
    sizes.write_text("".join(f"OmniPlayer-0.5.72-{abi}.apk {index * 1000} bytes\n" for index, abi in enumerate(ABIS, 1)), encoding="utf-8")
    subprocess.check_call([
        sys.executable,
        str(ROOT / "scripts/write_update_manifest.py"),
        "0.5.72",
        "liao-zc/OmniPlayer_Release",
        str(notes),
        str(sums),
        str(output),
        str(sizes),
    ])
    manifest = json.loads(output.read_text(encoding="utf-8"))
    assert manifest["version"] == "0.5.72"
    assert manifest["notes"] == "更新器优化说明"
    assert manifest["releaseUrl"] == "https://github.com/liao-zc/OmniPlayer_Release/releases/tag/v0.5.72"
    assert [asset["abi"] for asset in manifest["assets"]] == list(ABIS)
    assert all("OmniPlayer_Release/releases/download/v0.5.72/" in asset["url"] for asset in manifest["assets"])
    assert all(len(asset["sha256"]) == 64 for asset in manifest["assets"])
    assert [asset["size"] for asset in manifest["assets"]] == [1000, 2000, 3000, 4000]

print("Update manifest writer checks passed: 1/1")
