#!/usr/bin/env bash
# Called by android-emulator-runner. Keep this logic in a file: the action's
# script input is passed through a shell command and multiline blocks can be
# split incorrectly by the action's wrapper.
set +e
mkdir -p manual-shots
if [ -z "${OMNI_CI_ANDROID_TESTS:-}" ]; then
  echo 'No invalidated Android feature suites; instrumentation was reused from the successful content fingerprint.'
  printf 'apk_install\t0\ninstrumentation\t0\nui_regressions\t0\n' > manual-shots/android-stage-status.tsv
  exit 0
fi
gradle_cmd=gradle
if ! command -v "$gradle_cmd" >/dev/null 2>&1 && [ -f ./gradlew.bat ]; then
  gradle_cmd=./gradlew.bat
fi
if ! command -v "$gradle_cmd" >/dev/null 2>&1 && [ ! -f "$gradle_cmd" ]; then
  echo 'Gradle and the repository Gradle wrapper are unavailable.' >&2
  exit 1
fi
# The local AVD is reused between CI runs. Reset app-private state so stale
# torrent metadata from prior manual testing cannot make lifecycle tests hang.
adb uninstall com.OmniPlayer >/dev/null 2>&1
adb uninstall com.fmp.inspector >/dev/null 2>&1
adb install -r app/build/outputs/apk/debug/app-debug.apk
app_install_code=$?
if [ "$app_install_code" -eq 0 ]; then
  adb shell appops set com.OmniPlayer MANAGE_EXTERNAL_STORAGE allow
  # PlayerActivity requests this permission on API 33+. Grant it up front so
  # ActivityScenario tests cannot block behind the first-run system dialog.
  adb shell pm grant com.OmniPlayer android.permission.POST_NOTIFICATIONS
  adb install -r ui-inspector/build/outputs/apk/debug/ui-inspector-debug.apk
  inspector_install_code=$?
else
  inspector_install_code=125
fi
install_code=$((app_install_code == 0 && inspector_install_code == 0 ? 0 : 1))
instrumentation_code=125
ui_code=125
if [ "$install_code" -eq 0 ]; then
  network_proxy_args=()
  if [ -n "${OMNI_NETWORK_TEST_PROXY_PORT:-}" ]; then
    network_proxy_args+=("-Pandroid.testInstrumentationRunnerArguments.networkProxyPort=${OMNI_NETWORK_TEST_PROXY_PORT}")
  fi
  live_site_args=()
  if [ "${OMNI_SKIP_LIVE_SITE_ACCEPTANCE:-0}" = "1" ]; then
    # Keep offline fixture/UI tests running; external provider acceptance remains pending.
    live_site_args+=("-Pandroid.testInstrumentationRunnerArguments.notClass=com.omniplayer.NetworkSearchParityAcceptanceTest,com.omniplayer.NetworkBilibiliLiveAcceptanceTest")
    echo 'Live-site acceptance excluded by OMNI_SKIP_LIVE_SITE_ACCEPTANCE=1; report these cases as pending.'
  fi
  test_args=("-Pandroid.testInstrumentationRunnerArguments.class=${OMNI_CI_ANDROID_TESTS}")
  "$gradle_cmd" --no-daemon --max-workers=1 '-Pkotlin.compiler.execution.strategy=in-process' '-Dorg.gradle.jvmargs=-Xms96m -Xmx1024m -Xss1m -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2 -XX:ReservedCodeCacheSize=128m -Dfile.encoding=UTF-8' "${network_proxy_args[@]}" "${live_site_args[@]}" "${test_args[@]}" :app:connectedDebugAndroidTest
  instrumentation_code=$?
  if [ "$instrumentation_code" -ne 0 ]; then
    # The local emulator can briefly reject streamed package writes while it
    # finishes installing feature test APKs. Retry once after refreshing both
    # app packages; a real test failure still fails the second run.
    adb install -r app/build/outputs/apk/debug/app-debug.apk && \
      adb install -r ui-inspector/build/outputs/apk/debug/ui-inspector-debug.apk && \
      "$gradle_cmd" --no-daemon --max-workers=1 '-Pkotlin.compiler.execution.strategy=in-process' '-Dorg.gradle.jvmargs=-Xms96m -Xmx1024m -Xss1m -XX:+UseSerialGC -XX:ActiveProcessorCount=2 -XX:CICompilerCount=2 -XX:ReservedCodeCacheSize=128m -Dfile.encoding=UTF-8' "${network_proxy_args[@]}" "${live_site_args[@]}" "${test_args[@]}" :app:connectedDebugAndroidTest
    instrumentation_code=$?
  fi
  # Instrumentation may leave the Windows ADB daemon down after package
  # streaming. Restart it and reconnect before shell-driven screenshot tests.
  adb start-server
  adb wait-for-device
  bash scripts/run_ui_regressions.sh
  ui_code=$?
fi
printf 'apk_install\t%s\ninstrumentation\t%s\nui_regressions\t%s\n' \
  "$install_code" "$instrumentation_code" "$ui_code" \
  > manual-shots/android-stage-status.tsv
test "$install_code" -eq 0 &&
  test "$instrumentation_code" -eq 0 &&
    test "$ui_code" -eq 0
