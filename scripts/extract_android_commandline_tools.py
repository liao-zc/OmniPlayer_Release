"""Extract Android SDK tools archives with Windows long-path support."""
import os
from pathlib import Path, PurePosixPath
import shutil
import stat
import sys
from zipfile import ZipFile


def extended_path(path: str) -> str:
    absolute = os.path.abspath(path)
    if os.name == "nt" and not absolute.startswith("\\\\?\\"):
        return "\\\\?\\" + absolute
    return absolute


def extract(archive_path: Path, destination: Path, strip_first_component: bool = False) -> None:
    root = os.path.abspath(destination)
    os.makedirs(extended_path(root), exist_ok=True)
    with ZipFile(archive_path) as archive:
        for entry in archive.infolist():
            relative = PurePosixPath(entry.filename.replace("\\", "/"))
            if relative.is_absolute() or any(part in ("", ".", "..") for part in relative.parts):
                raise ValueError(f"Unsafe archive path: {entry.filename}")
            if relative.parts[0].endswith(":"):
                raise ValueError(f"Drive-qualified archive path is not allowed: {entry.filename}")
            if stat.S_ISLNK(entry.external_attr >> 16):
                raise ValueError(f"Symbolic links are not allowed: {entry.filename}")
            parts = relative.parts[1:] if strip_first_component else relative.parts
            if not parts:
                continue
            target = os.path.abspath(os.path.join(root, *parts))
            if os.path.commonpath((root, target)) != root:
                raise ValueError(f"Archive path escapes destination: {entry.filename}")
            output_path = extended_path(target)
            if entry.is_dir():
                os.makedirs(output_path, exist_ok=True)
                continue
            os.makedirs(extended_path(os.path.dirname(target)), exist_ok=True)
            with archive.open(entry) as source, open(output_path, "wb") as output:
                shutil.copyfileobj(source, output)


if __name__ == "__main__":
    strip_first_component = len(sys.argv) == 4 and sys.argv[3] == "--strip-first-component"
    if len(sys.argv) not in (3, 4) or (len(sys.argv) == 4 and not strip_first_component):
        raise SystemExit("Usage: extract_android_commandline_tools.py ARCHIVE DESTINATION [--strip-first-component]")
    extract(Path(sys.argv[1]), Path(sys.argv[2]), strip_first_component)
