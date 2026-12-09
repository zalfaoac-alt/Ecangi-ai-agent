#!/usr/bin/env bash
set -euo pipefail
send_mode="${1:?expected original or settled}"
[[ "$send_mode" == original || "$send_mode" == settled ]]
stable=org.ignacio.aiagent
trial=org.ignacio.aiagent.trial
echo "sdk.dir=$ANDROID_HOME" > local.properties
mkdir -p trial-output
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
# Record why instrumentation did not start if Gradle or the emulator exits early.
# Keep the original exit status and all existing acceptance checks.
preserve_trial_failure() {
  local status=$?
  timeout 15 adb logcat -d -v threadtime -s EagleApprovalProbe EagleClickSettle EagleD2ApprovalStage ImeTracker > trial-output/approval-stages.log 2>&1 || true
  printf '%s\n' "$send_mode" > trial-output/send-mode.txt
  if (( status != 0 )); then
    timeout 10 adb logcat -b crash -d -v threadtime > trial-output/instrumentation-crash.log 2>&1 || true
    timeout 10 adb logcat -d -v threadtime -s ActivityManager ActivityTaskManager AndroidRuntime TestRunner \
      > trial-output/instrumentation-startup.log 2>&1 || true
  fi
  return "$status"
}
trap preserve_trial_failure EXIT
gradle --no-daemon :app:assembleDebug --stacktrace
adb install app/build/outputs/apk/debug/app-debug.apk
adb shell "run-as $stable sh -c 'mkdir -p files && echo nav2-isolation-fixture > files/eagle-coexistence-proof'"
gradle --no-daemon :app:assembleDebug :app:connectedDebugAndroidTest -PeagleTrial=true \
  -Pandroid.testInstrumentationRunnerArguments.notClass=org.ecangi.agent.e2e.D2ScheduleRebootAcceptanceTest,org.ecangi.agent.e2e.D2ScheduleTimezoneAcceptanceTest,org.ecangi.agent.e2e.D2SchedulePermissionAcceptanceTest,org.ecangi.agent.e2e.D2DailyWallClockAcceptanceTest \
  -Pandroid.testInstrumentationRunnerArguments.eagleD2Send="$send_mode" \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true --stacktrace
apk=app/build/outputs/apk/debug/app-debug.apk
tools="$ANDROID_HOME/build-tools/35.0.0"
test -f "$apk"
"$tools/aapt" dump badging "$apk" > trial-output/package.txt
grep -q "^package: name='$trial' " trial-output/package.txt
grep -qx "application-label:'Eagle Trial'" trial-output/package.txt
"$tools/apksigner" verify --verbose --print-certs "$apk" > trial-output/signature.txt
grep -q 'Verified using v2 scheme.*: true' trial-output/signature.txt
adb shell pm path "$stable" | grep -q '^package:'
installed="$(adb shell pm path "$trial" | tr -d '\r' | sed -n 's/^package://p')"
test -n "$installed"
local_sha="$(sha256sum "$apk" | cut -d' ' -f1)"
installed_sha="$(adb shell "run-as $trial sha256sum '$installed'" | tr -d '\r' | cut -d' ' -f1)"
test "$installed_sha" = "$local_sha"
adb shell "run-as $stable cat files/eagle-coexistence-proof" | tr -d '\r' | grep -qx 'nav2-isolation-fixture'
adb shell "run-as $trial sh -c 'test ! -e files/eagle-coexistence-proof'"
# Both package IDs installed, and the original file stayed in its own sandbox.
printf 'commit=%s\nstandard_id=%s\ntrial_id=%s\noriginal_file_unchanged=true\ntrial_sandbox_isolated=true\ninstalled_apk_matches=true\n' \
  "$GITHUB_SHA" "$stable" "$trial" > trial-output/coexistence.txt
cp "$apk" trial-output/Eagle-Trial.apk
printf '%s  Eagle-Trial.apk\n' "$local_sha" > trial-output/SHA256.txt
