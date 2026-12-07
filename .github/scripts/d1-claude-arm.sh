#!/usr/bin/env bash
# Diagnostic only: the original acceptance sequence with one controlled variable (eagleSettle on/off).
set -u
mode="${1:?}"; arm="${2:?}"
echo "sdk.dir=$ANDROID_HOME" > local.properties
adb logcat -G 16M || true
adb logcat -c || true
gradle --no-daemon -q :app:dependencies --configuration debugAndroidTestRuntimeClasspath > resolved-classpath.txt 2>&1 || true
result=0
if [ "$mode" = original ]; then
  bash .github/scripts/eagle-trial-emulator.sh || result=$?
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
adb logcat -d -v threadtime -s EagleFirstFailure EagleDraftWipe EagleUiAction EagleClickSettle EagleMuteApprovalProbe EagleApprovalProbe EagleD0Approval EagleD0Stop ActivityTaskManager TestRunner AndroidRuntime > blocker-probe.log || true
adb logcat -d -b main -b system -b crash -v threadtime > full-logcat.log || true
gzip -9 -f full-logcat.log || true
echo "instrumentation_status=$result" > arm-result.txt
exit "$result"
