#!/usr/bin/env bash
set +e
mkdir -p manual-shots
PYTHON_BIN="${PYTHON_BIN:-python3}"
failed=0
: > manual-shots/ui-regression-status.tsv
for test_script in scripts/verify_home_rotation_and_magnet_settings.py scripts/verify_search_pages.py scripts/verify_recent_requirements.py scripts/verify_player_ui.py scripts/verify_local_player_ui.py scripts/verify_update_flow.py scripts/verify_update_fallback.py scripts/verify_dobt_subtitle_search.py scripts/verify_task_replay_controls.py scripts/verify_v0429.py scripts/verify_v0432.py scripts/verify_v0435.py scripts/verify_live_settings_ui.py; do
  printf 'START %s\n' "$test_script"
  "$PYTHON_BIN" "$test_script"
  result=$?
  printf '%s\t%s\n' "$test_script" "$result" | tee -a manual-shots/ui-regression-status.tsv
  if [ "$result" -ne 0 ]; then failed=1; fi
done
"$PYTHON_BIN" scripts/summarize_ci_results.py
exit "$failed"
