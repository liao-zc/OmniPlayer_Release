#!/usr/bin/env bash
set -euo pipefail

APP_ID="com.freemangnetplayer"
TEST_ID="${APP_ID}.test"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
TEST_APK="app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
PREVIOUS_APK="${PREVIOUS_APK:-ci-artifacts/OmniPlayer-previous.apk}"
RUNNER="${TEST_ID}/androidx.test.runner.AndroidJUnitRunner"
METHOD="com.omniplayer.UserDataInstallProbeTest#installationDataProbe"
mkdir -p manual-shots

test -s "$APP_APK"
test -s "$TEST_APK"
test -s "$PREVIOUS_APK"

run_probe() {
  local apk="$1" phase="$2" log="$3"
  adb install -r "$apk"
  adb install -r "$TEST_APK"
  # CI grants the same special access requested from users by the app.
  adb shell appops set "$APP_ID" MANAGE_EXTERNAL_STORAGE allow
  adb shell am instrument -w -e class "$METHOD" -e retentionPhase "$phase" "$RUNNER" \
    | tee "manual-shots/$log"
  grep -q 'OK (1 test)' "manual-shots/$log"
}

# Seed legacy app-private BT folders and app preferences from the previous release.
adb uninstall "$APP_ID" >/dev/null 2>&1 || true
run_probe "$PREVIOUS_APK" seed-previous uninstall-retention-seed.log

# An in-place upgrade must migrate the old folders and retain all settings.
run_probe "$APP_APK" verify-upgrade uninstall-retention-upgrade.log

# An actual uninstall/reinstall must retain Android/media content and restore preferences.
adb uninstall "$APP_ID"
run_probe "$APP_APK" verify-reinstall uninstall-retention-reinstall.log

cat manual-shots/uninstall-retention-upgrade.log manual-shots/uninstall-retention-reinstall.log \
  > manual-shots/uninstall-retention-verify.log
printf 'previous_version_seed\tPASS\nin_place_upgrade_retention\tPASS\nuninstall_reinstall_retention\tPASS\n' \
  > manual-shots/uninstall-retention-status.tsv
