#!/usr/bin/env bash
set -euo pipefail

APP_ID="com.freemangnetplayer"
TEST_ID="${APP_ID}.test"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
TEST_APK="app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
RUNNER="${TEST_ID}/androidx.test.runner.AndroidJUnitRunner"
METHOD="com.omniplayer.UserDataRetentionTest#retentionAcrossReinstall"
mkdir -p manual-shots

test -s "$APP_APK"
test -s "$TEST_APK"
adb install -r "$APP_APK"
adb install -r "$TEST_APK"
adb shell am instrument -w -e class "$METHOD" -e retentionPhase seed "$RUNNER" \
  | tee manual-shots/uninstall-retention-seed.log
adb uninstall "$APP_ID"
adb install "$APP_APK"
adb install -r "$TEST_APK"
adb shell am instrument -w -e class "$METHOD" -e retentionPhase verify "$RUNNER" \
  | tee manual-shots/uninstall-retention-verify.log
grep -q 'OK (1 test)' manual-shots/uninstall-retention-verify.log
