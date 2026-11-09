#!/usr/bin/env python3
"""Write release notes as UTF-8 without shell-dependent quoting."""
from pathlib import Path
import sys

NOTES = {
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
    notes = NOTES.get(version, f"OmniPlayer {version} feature and stability update.")
    Path(output).write_text(notes, encoding="utf-8", newline="")

if __name__ == "__main__":
    main()
