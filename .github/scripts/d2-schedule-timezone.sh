#!/usr/bin/env bash
set -euo pipefail
out=d2-android-evidence
pkg=org.ignacio.aiagent
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
case_class=org.ecangi.agent.e2e.D2ScheduleTimezoneAcceptanceTest
capture() {
  adb logcat -d -b crash -v threadtime > "$out/timezone-crash.log" || true
  adb shell dumpsys alarm | grep -F "$pkg" > "$out/timezone-alarm-registry.log" || true
}
trap capture EXIT
instrument() {
  local method="$1"
  adb shell am instrument -w -r -e class "$case_class#$method" "$runner" | tr -d '\r' | tee "$out/timezone-$method.log"
  grep -Fx "INSTRUMENTATION_STATUS: test=$method" "$out/timezone-$method.log"
  grep -Fx 'INSTRUMENTATION_STATUS_CODE: 0' "$out/timezone-$method.log"
  grep -Fx 'OK (1 test)' "$out/timezone-$method.log"
}
gradle --no-daemon :app:installDebug :app:installDebugAndroidTest --stacktrace
adb shell settings put global auto_time_zone 0
adb shell cmd alarm set-timezone Etc/UTC
test "$(adb shell getprop persist.sys.timezone | tr -d '\r\n')" = Etc/UTC
instrument armBeforeTimezoneChange
adb exec-out run-as "$pkg" cat files/d2_timezone_test_fixture.json > "$out/timezone-fixture.json"
notification_id="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["notification_id"])' "$out/timezone-fixture.json")"
notification_seen() {
  adb shell dumpsys notification | tr -d '\r' | awk -v pkg="$pkg" -v id="$notification_id" '
    index($0, "NotificationRecord(") && index($0, "pkg=" pkg " ") && index($0, " id=" id " ") { print }
  '
}
notification_seen > "$out/timezone-notification-before-change.log"
test ! -s "$out/timezone-notification-before-change.log"
adb shell date +%s > "$out/timezone-epoch-before-change.txt"
adb shell cmd alarm set-timezone Asia/Dubai
test "$(adb shell getprop persist.sys.timezone | tr -d '\r\n')" = Asia/Dubai
adb shell date +%s > "$out/timezone-epoch-after-change.txt"
printf 'before=Etc/UTC\nafter=Asia/Dubai\n' > "$out/timezone-change.txt"
# No app launch, direct receiver call or instrumentation until Android posts the matching record.
deadline=$((SECONDS + 70))
while true; do
  evidence="$(notification_seen)"
  if [[ -n "$evidence" ]]; then
    printf '%s\n' "$evidence" > "$out/timezone-notification-before-verifier.log"
    break
  fi
  if (( SECONDS >= deadline )); then echo 'No Android notification after changing the system time zone' >&2; exit 1; fi
  sleep 2
done
instrument inspectAfterHostObservedNotification
adb logcat -d -v threadtime -s D2Timezone:I > "$out/timezone-result.log"
grep -F 'D2_TIMEZONE_EVIDENCE' "$out/timezone-result.log"
