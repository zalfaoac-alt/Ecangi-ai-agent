#!/usr/bin/env bash
set -euo pipefail
mkdir -p device-evidence
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
adb install -r -g -t device-apks/app-debug.apk
adb install -r -g -t device-apks/app-debug-androidTest.apk
runner=org.ignacio.aiagent.test/androidx.test.runner.AndroidJUnitRunner
run_tests() {
  local label="$1" classes="$2" count="$3"
  shift 3
  adb shell am instrument -w -r -e class "$classes" "$@" "$runner" | tee "device-evidence/$label.txt"
  grep -F "OK ($count test" "device-evidence/$label.txt"
  grep -F "INSTRUMENTATION_CODE: -1" "device-evidence/$label.txt"
  if grep -E 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_STATUS_CODE: -[12]' "device-evidence/$label.txt"; then exit 1; fi
}
prefix=org.ecangi.agent.e2e
run_tests chat "$prefix.DeviceChatContractsTest,$prefix.SilentTurnAcceptanceTest,$prefix.ChatEndToEndTest#greetingIsAnsweredNaturallyWithGeneralLabel,$prefix.ChatEndToEndTest#stopDuringPendingModelRequestNeverShowsLaterAnswer" 7
run_tests approval "$prefix.DeviceApprovalContractsTest" 1
run_tests blocked "$prefix.DeviceBlockedNotificationTest" 1
run_tests restart-seed "$prefix.DeviceRestartContractsTest#aPersistRealLessonAndOwnerStop" 1
adb shell am force-stop org.ignacio.aiagent
run_tests restart-verify "$prefix.DeviceRestartContractsTest#bReloadLessonAndProveStopBlocksNewProviderCalls" 1 -e eagleRequireFreshProcess true
