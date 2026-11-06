import json
import sys
from pathlib import Path

path = Path(sys.argv[1])
try:
    state = json.loads(path.read_text(encoding="utf-8"))
except Exception as exc:
    print("### BTIH playback diagnostics\n\nState file unavailable: " + str(exc))
    raise SystemExit(0)

fields = (
    ("Metadata", "metadata"),
    ("Files", "fileCount"),
    ("Peers", "peers"),
    ("Seeds", "seeds"),
    ("DHT nodes", "dhtNodes"),
    ("Downloaded bytes", "downloaded"),
    ("Decoder", "decoder"),
    ("Local-file playback", "playbackFromLocalFile"),
    ("Video height", "videoHeight"),
    ("Duration ms", "duration"),
    ("First-frame time", "renderedFrameAt"),
    ("Position ms", "position"),
    ("Playback error", "playerError"),
    ("Status", "status"),
    ("Network", "networkMessage"),
)
state["fileCount"] = len(state.get("files", []))
print("### BTIH playback diagnostics\n")
for label, key in fields:
    print(f"- **{label}:** {state.get(key, '')}")
print("\n### Selected media diagnostics\n")
selected_index = state.get("currentFile")
selected_file = next((row for row in state.get("files", []) if row.get("index") == selected_index), {})
print(f"- **Selected torrent file:** `{json.dumps(selected_file, ensure_ascii=False)}`")
for label, key in (
    ("Selected file index", "currentFile"),
    ("Selected file path", "localPlaybackPath"),
    ("Selected file candidates", "localPlaybackCandidates"),
    ("Player class", "playerClass"),
    ("Player debug", "playerDebug"),
):
    print(f"- **{label}:** `{json.dumps(state.get(key, ''), ensure_ascii=False)}`")

if len(sys.argv) > 2:
    log_path = Path(sys.argv[2])
    if log_path.is_file():
        needles = ("libvlc", "avcodec", "xvid", "mpeg-4", "decoder", "vout", "surface", "texture")
        rows = [line.strip() for line in log_path.read_text(encoding="utf-8", errors="replace").splitlines()
                if any(needle in line.lower() for needle in needles)]
        print("\n### Filtered decoder and video-output logcat\n")
        for line in rows[-60:]:
            print(f"- `{line[:700]}`")
