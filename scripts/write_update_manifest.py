#!/usr/bin/env python3
"""Build an API-free update manifest for one public GitHub release."""
import json
from pathlib import Path
import re
import sys

ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")


def main() -> None:
    if len(sys.argv) not in (6, 7):
        raise SystemExit("usage: write_update_manifest.py VERSION OWNER/REPO NOTES SHA256SUMS OUTPUT [APK-SIZES]")
    version, repository, notes_path, sums_path, output_path = sys.argv[1:6]
    if not re.fullmatch(r"\d+\.\d+\.\d+", version):
        raise SystemExit(f"Invalid release version: {version}")
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
        raise SystemExit(f"Invalid GitHub repository: {repository}")

    hashes: dict[str, str] = {}
    for line in Path(sums_path).read_text(encoding="utf-8").splitlines():
        match = re.fullmatch(r"([0-9a-fA-F]{64})\s+[* ]?(OmniPlayer-[^/\\]+\.apk)", line)
        if match:
            hashes[match.group(2)] = match.group(1).lower()

    sizes: dict[str, int] = {}
    if len(sys.argv) == 7:
        for line in Path(sys.argv[6]).read_text(encoding="utf-8").splitlines():
            match = re.fullmatch(r"(OmniPlayer-[^/\\]+\.apk)\s+(\d+)\s+bytes", line.strip())
            if match:
                sizes[match.group(1)] = int(match.group(2))

    tag = f"v{version}"
    assets = []
    for abi in ABIS:
        name = f"OmniPlayer-{version}-{abi}.apk"
        digest = hashes.get(name)
        if digest is None:
            raise SystemExit(f"SHA256SUMS has no valid hash for {name}.")
        assets.append({
            "abi": abi,
            "name": name,
            "url": f"https://github.com/{repository}/releases/download/{tag}/{name}",
            "sha256": digest,
            "size": sizes.get(name, 0),
        })

    notes = Path(notes_path).read_text(encoding="utf-8")
    manifest = {
        "version": version,
        "releaseUrl": f"https://github.com/{repository}/releases/tag/{tag}",
        "notes": notes,
        "assets": assets,
    }
    encoded = (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    Path(output_path).write_bytes(encoded)
    if Path(output_path).read_bytes() != encoded:
        raise SystemExit("Manifest write verification failed.")


if __name__ == "__main__":
    main()
