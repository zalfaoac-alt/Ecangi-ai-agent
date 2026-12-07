#!/usr/bin/env bash
# Diagnostic only. Same driver and dependencies for both exact source revisions.
set -euo pipefail
mkdir -p d1-ab-evidence
result=0
echo "sdk.dir=$ANDROID_HOME" > local.properties
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
# No repeated compilation failures or blind retry: compile once before the bounded experiment.
gradle --no-daemon :app:compileDebugAndroidTestKotlin -PeagleTrial=true --stacktrace
run_case() {
  local label="$1" classes="$2" status=0
  mkdir -p "d1-ab-evidence/$label"
  rm -rf app/build/outputs/androidTest-results/connected
  adb logcat -c
  adb shell log -t EagleD1AB "arm=$D1_AB_ARM api=$D1_AB_API case=$label start"
  gradle --no-daemon :app:connectedDebugAndroidTest -PeagleTrial=true \
    "-Pandroid.testInstrumentationRunnerArguments.class=$classes" \
    -Pandroid.testInstrumentationRunnerArguments.eagleSettle=on --stacktrace || status=$?
  printf 'exit=%s\n' "$status" > "d1-ab-evidence/$label/status.txt"
  adb logcat -d -v threadtime -s EagleD1AB EagleDraftGuard EagleFirstFailure EagleClickSettle EagleUiAction EagleD0Approval EagleD0Stop AndroidRuntime TestRunner ActivityTaskManager > "d1-ab-evidence/$label/logcat.txt"
  adb logcat -b crash -d -v threadtime > "d1-ab-evidence/$label/crash.txt"
  if [[ -d app/build/outputs/androidTest-results/connected ]]; then
    cp -a app/build/outputs/androidTest-results/connected "d1-ab-evidence/$label/xml"
  fi
  if ! find "d1-ab-evidence/$label" -name 'TEST-*.xml' -print -quit | grep -q .; then
    echo "Missing JUnit evidence for $label" >&2
    return 2
  fi
  if (( status != 0 )); then result=1; fi
}
focused=org.ecangi.agent.e2e.LiveWorkspaceAcceptanceTest#pendingApprovalDismissesTheQuestionLadderBeforeAnySecondWrite
for i in $(seq 1 10); do
  run_case "focused-$i" "$focused"
done
classes="$(grep -o 'testInstrumentationRunnerArguments.class=[^ ]*' .github/scripts/run-remediation-emulator.sh | head -1 | cut -d= -f2)"
test -n "$classes"
run_case shared-family "$classes"
run_case navigation org.ecangi.agent.e2e.ChatNavigationAcceptanceTest
run_case immediate-stop org.ecangi.agent.e2e.ChatEndToEndTest#immediateStopDuringUiTransitionNeverShowsLaterAnswer
printf 'result=%s\n' "$result" > d1-ab-evidence/result.txt
exit "$result"
