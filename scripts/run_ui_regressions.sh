#!/usr/bin/env bash
set +e
mkdir -p manual-shots
PYTHON_BIN="${PYTHON_BIN:-python3}"
failed=0
: > manual-shots/ui-regression-status.tsv
groups="${OMNI_CI_GROUPS:-magnet,live,network}"
tests=()
if [[ "${OMNI_CI_UI_CHECKS+x}" == "x" ]]; then
  if [[ -n "$OMNI_CI_UI_CHECKS" ]]; then IFS=',' read -ra tests <<< "$OMNI_CI_UI_CHECKS"; fi
else
  if [[ ",$groups," == *,magnet,* ]]; then tests+=(scripts/verify_home_rotation_and_magnet_settings.py scripts/verify_search_pages.py scripts/verify_dobt_subtitle_search.py); fi
  if [[ ",$groups," == *,live,* ]]; then tests+=(scripts/verify_live_settings_ui.py); fi
fi
if [[ ${#tests[@]} -eq 0 ]]; then
  echo 'No invalidated UI feature suite; previous result reused.'
  "$PYTHON_BIN" scripts/summarize_ci_results.py
  exit 0
fi
for test_script in "${tests[@]}"; do
  printf 'START %s\n' "$test_script"
  "$PYTHON_BIN" "$test_script"
  result=$?
  printf '%s\t%s\n' "$test_script" "$result" | tee -a manual-shots/ui-regression-status.tsv
  if [ "$result" -ne 0 ]; then failed=1; fi
done
"$PYTHON_BIN" scripts/summarize_ci_results.py
exit "$failed"
