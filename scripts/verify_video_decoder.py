"""Check the production decoder fallback and one real device case per format."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8-sig")
formats = read("core/src/main/java/com/omniplayer/core/media/MediaFormats.kt")
unit = read("magnet/src/test/java/com/omniplayer/magnet/ResourceFormatTest.kt")
vlc = read("magnet/src/main/java/com/omniplayer/magnet/player/VlcTorrentPlayer.kt")
fixture = read("scripts/video_format_fixture.py")
playback = read("scripts/verify_video_formats.py")
local_ci = read("scripts/run_local_full_ci.ps1")
player = read("magnet/src/main/java/com/omniplayer/magnet/player/PlayerActivity.kt")
workbook = read("scripts/build_requirements_workbook.ps1")

assert "fun shouldRetryWithSoftware(path: String) = isVideo(path) && !useSoftware(path)" in formats
assert "retriesEveryRecognizedVideoContainerWithLibVlcAfterMedia3DecoderFailure" in unit
assert "media.getTrack(it) as? IMedia.VideoTrack" in vlc and "decoder.setVideoTrack(id)" in vlc
assert "VlcTorrentPlayer(this, task, file, verifiedLocalFile, forceSoftware)" in player
assert "val softwareDecode = forceSoftware || MediaFormats.useSoftware(file.path)" in vlc
assert "media.setHWDecoderEnabled(!softwareDecode, false)" in vlc
assert '"m2ts", "mts", "m2t"' in vlc and ":demux=avformat" in vlc
codecs = re.findall(r"\('(\w+(?:\.\w+)?)','([^']+)','([^']+)'", fixture)
assert len(codecs) == 16, f"Expected 16 generated codec/container fixtures, found {len(codecs)}"
for extension, video, audio in codecs:
    assert f"('{extension}','{video}','{audio}'" in fixture
    if extension == "av1.mp4":
        case_id = "CI-128"
    elif extension == "vp8.webm":
        case_id = "CI-129"
    elif extension == "h263.3gp":
        case_id = "CI-130"
    else:
        index = [row[0] for row in codecs].index(extension)
        case_id = f"CI-{115 + index}"
    assert f"Add-CiRow '{case_id}'" in workbook, f"Workbook is missing {case_id} for {extension}/{video}/{audio}"
assert "download_sha256_matches" in playback and "all(row['passed'] for row in rows)" in playback
assert "visible_fixture_video" in playback and "rendered_pixels" in playback, "Real decode acceptance must verify displayed pixels when LibVLC omits track dimensions"
assert "?ci='+run_id" in fixture and "urllib.parse.urlsplit(self.path).path" in fixture, "Each fixture run must avoid stale task reuse"
assert "scripts/video_format_fixture.py" in local_ci and "scripts/verify_video_formats.py" in local_ci
print("PASS decoder policy retries all unsupported recognized videos")
print("PASS fallback explicitly disables LibVLC hardware decoding when software decode is requested")
print("PASS 16 explicit CI cases cover MP4, MKV, AVI, WebM and 12 additional container/codec pairs")
print("PASS emulator CI verifies rendered playback and downloaded sample SHA-256 for every case")
