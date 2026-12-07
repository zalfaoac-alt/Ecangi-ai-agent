#!/usr/bin/env bash
# Diagnostic only: the original acceptance sequence with one controlled variable (eagleSettle on/off).
set -u
mode="${1:?}"; arm="${2:?}"
echo "sdk.dir=$ANDROID_HOME" > local.properties
adb logcat -G 16M || true
adb logcat -c || true
result=0
if [ "$mode" = familyloop ]; then
  flavor=""; [ "${3:-}" = trial ] && flavor="-PeagleTrial=true"
  classes="$(grep -o 'testInstrumentationRunnerArguments.class=[^ ]*' .github/scripts/run-remediation-emulator.sh | head -1 | cut -d= -f2)"
  test -n "$classes"
  for i in 1 2 3 4 5; do
    adb shell log -t EagleDraftLoop "iteration $i begin arm=$arm" || true
    gradle --no-daemon :app:connectedDebugAndroidTest $flavor "-Pandroid.testInstrumentationRunnerArguments.class=$classes" \
      "-Pandroid.testInstrumentationRunnerArguments.eagleArm=$arm" "-Pandroid.testInstrumentationRunnerArguments.eagleSettle=${SETTLE:-off}" --stacktrace || result=$?
    mkdir -p "loop-xml/$i" && cp app/build/outputs/androidTest-results/connected/*/*.xml "loop-xml/$i/" 2>/dev/null || true
  done
elif [ "$mode" = original ]; then
  bash .github/scripts/eagle-trial-emulator.sh || result=$?
elif [ "$mode" = draftloop ]; then
  flavor=""; [ "${3:-}" = trial ] && flavor="-PeagleTrial=true"
  for i in 1 2 3 4 5; do
    adb shell log -t EagleDraftLoop "iteration $i begin" || true
    gradle --no-daemon :app:connectedDebugAndroidTest $flavor \
      "-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.ChatEndToEndTest" --stacktrace || result=$?
    mkdir -p "loop-xml/$i" && cp app/build/outputs/androidTest-results/connected/*/*.xml "loop-xml/$i/" 2>/dev/null || true
  done
elif [ "$mode" = trial ]; then
  gradle --no-daemon :app:connectedDebugAndroidTest -PeagleTrial=true \
    "-Pandroid.testInstrumentationRunnerArguments.eagleSettle=$arm" --stacktrace || result=$?
else
  classes="$(grep -o 'testInstrumentationRunnerArguments.class=[^ ]*' .github/scripts/run-remediation-emulator.sh | head -1 | cut -d= -f2)"
  test -n "$classes"
  adb shell cmd connectivity airplane-mode enable || true
  gradle --no-daemon :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$classes" \
    "-Pandroid.testInstrumentationRunnerArguments.eagleSettle=$arm" --stacktrace || result=$?
fi
adb logcat -d -v threadtime -s EagleExp EagleClickSettle EagleD0Stop EagleDraftLoop EagleDraftGuard EagleFirstFailure EagleDraftWipe EagleUiAction EagleClickSettle EagleMuteApprovalProbe EagleApprovalProbe EagleD0Approval EagleD0Stop ActivityTaskManager TestRunner AndroidRuntime > blocker-probe.log || true
adb logcat -d -b main -b system -b crash -v threadtime > full-logcat.log || true
gzip -9 -f full-logcat.log || true
echo "instrumentation_status=$result" > arm-result.txt
exit "$result"
