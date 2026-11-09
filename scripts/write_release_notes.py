#!/usr/bin/env python3
"""Write release notes as UTF-8 without shell-dependent quoting."""
from pathlib import Path
import sys

NOTES = {
    "0.5.21": (
        "\u4fee\u590d\u78c1\u64ad\u641c\u7d22\u5f15\u64ce\u7ba1\u7406\u4e2d\u7684\u4e2d\u6587\u4e71\u7801\u6587\u6848\uff1b"
        "\u5b8c\u5584 Bilibili \u5b63\u5267\u5168\u96c6\u63d0\u53d6\u3001\u5bfc\u822a\u9879\u8fc7\u6ee4\u548c\u516c\u5f00\u5267\u96c6\u64ad\u653e\u5730\u5740\u9a8c\u8bc1\uff1b"
        "\u7f51\u7edc\u5267\u96c6\u7ee7\u7eed\u7531 App \u5185 Media3 \u64ad\u653e\u5668\u64ad\u653e\uff0c\u4f7f\u7528 TextureView \u6309\u89c6\u9891\u65cb\u8f6c\u5143\u6570\u636e\u663e\u793a\u753b\u9762\uff1b"
        "\u65e0\u6cd5\u901a\u8fc7\u516c\u5f00\u63a5\u53e3\u83b7\u53d6\u7684\u5185\u5bb9\u4fdd\u7559\u6743\u9650\u63d0\u793a\uff0c\u4e0d\u7ed5\u8fc7\u4f1a\u5458\u6216 DRM \u6821\u9a8c\u3002"
    ),
    "0.5.20": (
        "\u4fee\u590d\u591a\u4e2a\u76f4\u64ad\u6e90\u52a0\u8f7d\u65f6\u7684\u9000\u51fa\u95ee\u9898\uff0c"
        "\u76f4\u64ad\u9891\u9053\u7f13\u5b58\u6539\u7528\u6587\u4ef6\u4fdd\u5b58\uff0c\u5927\u5217\u8868\u5728\u540e\u53f0\u5904\u7406\uff1b"
        "\u7edf\u4e00\u7f51\u7ad9\u3001\u76f4\u64ad\u6e90\u548c\u78c1\u529b\u641c\u7d22\u6e90\u8bbe\u7f6e\u5361\u7247\uff1b"
        "\u4fee\u590d\u78c1\u529b\u64ad\u653e\u8fd4\u56de\u641c\u7d22\u9875\u65f6\u7684\u8fc7\u671f\u672a\u5b8c\u6210\u63d0\u793a\u3002"
    ),
    "0.5.19": (
        "\u4fee\u590d Bilibili \u5267\u96c6\u8bef\u8df3\u6d4f\u89c8\u5668\uff1b"
        "\u8bc6\u522b\u641c\u7d22\u5361\u7247 goto_url\u3001season_id \u5e76\u4ece\u516c\u5f00\u63a5\u53e3\u8865\u5168\u5267\u96c6\uff1b"
        "\u7f51\u64ad\u89c6\u9891\u4f7f\u7528\u5185\u7f6e\u64ad\u653e\u5668\uff0c"
        "\u6309\u65cb\u8f6c\u5143\u6570\u636e\u4fee\u6b63\u753b\u9762\u5e76\u907f\u5f00\u72b6\u6001\u680f\u3002"
        "\u5f53\u524d\u7f51\u7edc\u65e0\u6cd5\u8fde\u63a5 Bilibili \u5f00\u653e\u63a5\u53e3\uff0c\u771f\u5b9e\u7ad9\u70b9\u5b8c\u6574\u96c6\u6570\u53ca\u9010\u96c6\u9996\u5e27\u672a\u5b9e\u6d4b\uff0c\u672a\u6807\u8bb0\u5b9e\u7ad9\u9a8c\u6536\u901a\u8fc7\u3002"
    ),
}

def main() -> None:
    if len(sys.argv) != 3:
        raise SystemExit("usage: write_release_notes.py VERSION OUTPUT")
    version, output = sys.argv[1:]
    notes = NOTES.get(version)
    if notes is None:
        raise SystemExit(f"Chinese release notes are required for version {version}.")
    if "\ufffd" in notes or any(ord(char) < 32 and char not in "\r\n\t" for char in notes):
        raise SystemExit("Release notes contain invalid or garbled characters.")
    if not any("\u4e00" <= char <= "\u9fff" for char in notes):
        raise SystemExit("Release notes must include a Chinese description.")
    encoded = notes.encode("utf-8", errors="strict")
    Path(output).write_bytes(encoded)
    if Path(output).read_bytes().decode("utf-8", errors="strict") != notes:
        raise SystemExit("Release notes UTF-8 round-trip failed.")

if __name__ == "__main__":
    main()
