#!/usr/bin/env bash
# Called by android-emulator-runner. Keep this logic in a file: the action's
# script input is passed through a shell command and multiline blocks can be
# split incorrectly by the action's wrapper.
set +e
mkdir -p manual-shots
adb install -r app/build/outputs/apk/debug/app-debug.apk
app_install_code=$?
if [ "$app_install_code" -eq 0 ]; then
  adb shell appops set com.OmniPlayer MANAGE_EXTERNAL_STORAGE allow
  adb install -r ui-inspector/build/outputs/apk/debug/ui-inspector-debug.apk
  inspector_install_code=$?
else
  inspector_install_code=125
fi
install_code=$((app_install_code == 0 && inspector_install_code == 0 ? 0 : 1))
instrumentation_code=125
ui_code=125
if [ "$install_code" -eq 0 ]; then
  gradle --no-daemon --max-workers=2 '-Pkotlin.compiler.execution.strategy=in-process' connectedDebugAndroidTest
  instrumentation_code=$?
  if [ "$instrumentation_code" -ne 0 ]; then
    # The local emulator can briefly reject streamed package writes while it
    # finishes installing feature test APKs. Retry once after refreshing both
    # app packages; a real test failure still fails the second run.
    adb install -r app/build/outputs/apk/debug/app-debug.apk && \
      adb install -r ui-inspector/build/outputs/apk/debug/ui-inspector-debug.apk && \
      gradle --no-daemon --max-workers=2 '-Pkotlin.compiler.execution.strategy=in-process' connectedDebugAndroidTest
    instrumentation_code=$?
  fi
  bash scripts/run_ui_regressions.sh
  ui_code=$?
fi
printf 'apk_install\t%s\ninstrumentation\t%s\nui_regressions\t%s\n' \
  "$install_code" "$instrumentation_code" "$ui_code" \
  > manual-shots/android-stage-status.tsv
test "$install_code" -eq 0 &&
  test "$instrumentation_code" -eq 0 &&
    test "$ui_code" -eq 0
