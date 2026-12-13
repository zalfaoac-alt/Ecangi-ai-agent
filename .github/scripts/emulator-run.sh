#!/usr/bin/env bash
set -u
echo "sdk.dir=$ANDROID_HOME" > local.properties
df -h / ; adb shell df -h /data || true
# Root cause of the intermittent UI timeouts and the Compose detach crash on the emulator: the soft-keyboard (IME)
# insets animation stalls there (logcat: FrameTracker "force finish ... IME_INSETS_*", one held 38 s), so Compose never
# becomes idle and clicks land on a moving layout. No test needs the on-screen keyboard (text is entered through
# Compose semantics), so every input method is disabled for the test run.
for ime in $(adb shell ime list -s | tr -d '\r'); do adb shell ime disable "$ime" || true; done
adb shell ime list -s || true
bash .github/scripts/reset-emulator-launcher.sh || exit 1
target=org.ignacio.aiagent
test_runner=org.ignacio.aiagent.test/androidx.test.runner.AndroidJUnitRunner
c2=org.ecangi.agent.e2e.C2RestoreDeviceTest
kept="$c2#aKeptOldCopyIsMergedOnlyOnRequestAndDeletedOnlyOnRequest"
test_scope=("-Pandroid.testInstrumentationRunnerArguments.class=$kept")
if [ "${GITHUB_REF_NAME:-}" = "phase-health-report-dot" ] || [ "${GITHUB_REF_NAME:-}" = "phase-morning" ] || [ "${GITHUB_REF_NAME:-}" = "phase-morning-2" ]; then
  test_scope+=("-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.HealthReportAcceptanceTest")
fi
gradle --no-daemon :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true "${test_scope[@]}" --stacktrace
test_status=$?
mkdir -p emulator-evidence/usage-diagnostic
record() {
  local name="$1" selection="$2" expected="$3"
  local file="emulator-evidence/usage-diagnostic/$name.txt"
  adb shell am instrument -w -r -e class "$selection" "$test_runner" >"$file" || return 1
  if [ "$expected" = pass ]; then
    grep -Eq '^OK \(1 test\)' "$file" || { cat "$file"; return 1; }
  else
    grep -q 'never read as memory by itself expected:<null> but was:<Day(calls=5, input=0, cached=0, output=0)>' "$file" || { cat "$file"; return 1; }
  fi
  echo "USAGE_DIAGNOSTIC $name expected=$expected observed=$expected"
}
pair() {
  local name="$1" predecessor="$2" expected="$3"
  adb shell pm clear "$target" | grep -q Success || return 1
  record "$name-predecessor" "$predecessor" pass &&
    record "$name-c2" "$kept" "$expected"
}
pair health 'org.ecangi.agent.e2e.HealthReportAcceptanceTest#selfAuditSummaryCopiesOnlyPublicSafeEvidenceFromTheHealthDialog' pass || test_status=1
pair phone 'org.ecangi.agent.e2e.PhoneLaunchReceiptAcceptanceTest#auditNeverHandsOffAnIntentOrEntersTheAccessibilityTool' pass || test_status=1
pair schedule 'org.ecangi.agent.iaaa.schedule.ScheduleDeliveryAndroidTest#auditOriginInWorkerInputPreventsReminderDeliveryAfterContextLoss' pass || test_status=1
pair c2_same_day "$c2#aRestoreInterruptedAfterAWriteResumesWithoutDuplicatesAndIsVerified" collision || test_status=1
mkdir -p emulator-evidence/screenshots
adb pull /sdcard/Android/data/org.ignacio.aiagent/files/ignacio-ui-screenshots emulator-evidence/screenshots/ || true
adb logcat -d > emulator-evidence/logcat.txt || true
find emulator-evidence/screenshots -type f -name '*.png' -print | sort > emulator-evidence/screenshots-list.txt
if [ -s emulator-evidence/screenshots-list.txt ]; then
  (cd emulator-evidence/screenshots && zip -r ../screenshots-all.zip .)
else
  echo 'No emulator screenshot was captured' > emulator-evidence/no-screenshots.txt
fi
echo "gradle_exit_status=$test_status"
exit "$test_status"
