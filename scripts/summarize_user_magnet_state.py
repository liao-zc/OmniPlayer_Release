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
