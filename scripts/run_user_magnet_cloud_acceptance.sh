#!/usr/bin/env bash
set -o pipefail

hash="${1:?Pass the target BTIH as the first argument}"
mkdir -p manual-shots/user-magnet

set +e
gradle --no-daemon :app:connectedFullAcceptanceTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.omniplayer.UserMagnetAcceptanceTest#suppliedMagnetResolvesAndRendersVideo \
  -Pandroid.testInstrumentationRunnerArguments.realMagnetAcceptance=true \
  -Pandroid.testInstrumentationRunnerArguments.hash="$hash" \
  2>&1 | tee manual-shots/user-magnet/instrumentation.log
result=${PIPESTATUS[0]}
set -e

for attempt in $(seq 1 20); do
  adb reconnect device >/dev/null 2>&1 || true
  if adb shell getprop sys.boot_completed 2>/dev/null | grep -q '^1$'; then break; fi
  sleep 2
done

adb shell run-as com.OmniPlayer cat files/torrent-check.json > manual-shots/user-magnet/torrent-check.json 2>/dev/null || true
adb logcat -d -t 5000 > manual-shots/user-magnet/logcat.txt 2>&1 || true
python3 scripts/summarize_user_magnet_state.py \
  manual-shots/user-magnet/torrent-check.json \
  manual-shots/user-magnet/logcat.txt \
  manual-shots/user-magnet/instrumentation.log >> "$GITHUB_STEP_SUMMARY" || true

if [[ -s manual-shots/user-magnet/torrent-check.json ]]; then
  diagnostic_path=$(python3 -c 'import json; print(json.load(open("manual-shots/user-magnet/torrent-check.json")).get("diagnosticFile", ""))')
  echo "Acceptance diagnostic file: $diagnostic_path"
  if [[ -n "$diagnostic_path" ]]; then
    adb shell run-as com.OmniPlayer cat "$diagnostic_path" > /tmp/omniplayer-acceptance.avi 2>manual-shots/user-magnet/avi-export-error.txt || true
  fi
  if [[ -s /tmp/omniplayer-acceptance.avi ]]; then
    echo '### Selected file FFmpeg probe' >> "$GITHUB_STEP_SUMMARY"
    wc -c /tmp/omniplayer-acceptance.avi >> "$GITHUB_STEP_SUMMARY"
    ffprobe -v error -select_streams v:0 -show_entries stream=codec_name,codec_tag_string,width,height,r_frame_rate -of json /tmp/omniplayer-acceptance.avi 2>&1 | tee -a "$GITHUB_STEP_SUMMARY" || true
    ffmpeg -v error -i /tmp/omniplayer-acceptance.avi -frames:v 1 -f null - 2>&1 | tee -a "$GITHUB_STEP_SUMMARY" || true
    cp /tmp/omniplayer-acceptance.avi manual-shots/user-magnet/acceptance-candidate.avi
    sha256sum manual-shots/user-magnet/acceptance-candidate.avi | tee -a "$GITHUB_STEP_SUMMARY"
    rm -f /tmp/omniplayer-acceptance.avi
    adb shell run-as com.OmniPlayer rm -f "$diagnostic_path" 2>/dev/null || true
  else
    echo 'AVI export did not produce a local file.' >> "$GITHUB_STEP_SUMMARY"
    cat manual-shots/user-magnet/avi-export-error.txt >> "$GITHUB_STEP_SUMMARY" 2>/dev/null || true
  fi
fi

cat "$GITHUB_STEP_SUMMARY"
exit "$result"
