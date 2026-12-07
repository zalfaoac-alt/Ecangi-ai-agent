#!/usr/bin/env bash
# Diagnostic only. Collector arm (control|main) via eagleArm; keyboard sync fixed ON (eagleSettle=on).
set -u
mode="${1:?}"; arm="${2:?}"
echo "sdk.dir=$ANDROID_HOME" > local.properties
adb logcat -G 16M || true
adb logcat -c || true
adb shell log -t EagleExp "receipt collector=$arm settle=on mode=$mode" || true
result=0
classes="$(grep -o 'testInstrumentationRunnerArguments.class=[^ ]*' .github/scripts/run-remediation-emulator.sh | head -1 | cut -d= -f2)"
if [ "$mode" = focused ]; then
  for i in $(seq 1 10); do
    adb shell log -t EagleDraftLoop "iteration $i begin arm=$arm" || true
    gradle --no-daemon :app:connectedDebugAndroidTest \
      "-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.LiveWorkspaceAcceptanceTest#pendingApprovalDismissesTheQuestionLadderBeforeAnySecondWrite" \
      "-Pandroid.testInstrumentationRunnerArguments.eagleArm=$arm" --stacktrace || result=$?
    mkdir -p "loop-xml/$i" && cp app/build/outputs/androidTest-results/connected/*/*.xml "loop-xml/$i/" 2>/dev/null || true
  done
else
  test -n "$classes"
  for i in 1 2 3; do
    adb shell log -t EagleDraftLoop "iteration $i begin arm=$arm" || true
    gradle --no-daemon :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$classes,org.ecangi.agent.e2e.ChatEndToEndTest" \
      "-Pandroid.testInstrumentationRunnerArguments.eagleArm=$arm" --stacktrace || result=$?
    mkdir -p "loop-xml/$i" && cp app/build/outputs/androidTest-results/connected/*/*.xml "loop-xml/$i/" 2>/dev/null || true
  done
fi
adb logcat -d -v threadtime -s EagleExp EagleD0Stop EagleDraftLoop EagleDraftGuard EagleFirstFailure EagleUiAction EagleClickSettle EagleApprovalProbe EagleD0Approval ActivityTaskManager TestRunner AndroidRuntime > blocker-probe.log || true
adb logcat -d -b main -b system -b crash -v threadtime > full-logcat.log || true
gzip -9 -f full-logcat.log || true
echo "instrumentation_status=$result" > arm-result.txt
exit "$result"
