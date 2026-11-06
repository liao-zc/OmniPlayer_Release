import json
import sys
from pathlib import Path

path = Path(sys.argv[1])
try:
    state = json.loads(path.read_text(encoding="utf-8"))
except Exception as exc:
    state = None
    marker = "no video frame or duration was produced: "
    for candidate in sys.argv[2:]:
        candidate_path = Path(candidate)
        if not candidate_path.is_file():
            continue
        raw = candidate_path.read_bytes()
        try:
            content = raw.decode("utf-8-sig")
        except UnicodeDecodeError:
            content = raw.decode("utf-16", errors="replace")
        for line in content.splitlines():
            if marker in line:
                try:
                    state = json.loads(line.split(marker, 1)[1])
                    break
                except Exception:
                    pass
        if state is not None:
            break
    if state is None:
        print("### BTIH playback diagnostics\n\nState file and instrumentation failure snapshot unavailable: " + str(exc))
        raise SystemExit(0)
    path.write_text(json.dumps(state, ensure_ascii=False), encoding="utf-8")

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
        raw = log_path.read_bytes()
        try:
            content = raw.decode("utf-8-sig")
        except UnicodeDecodeError:
            content = raw.decode("utf-16", errors="replace")
        rows = [line.strip() for line in content.splitlines()
                if any(needle in line.lower() for needle in needles)]
        print("\n### Filtered decoder and video-output logcat\n")
        for line in rows[-60:]:
            print(f"- `{line[:700]}`")
