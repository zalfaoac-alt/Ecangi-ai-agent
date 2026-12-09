#!/usr/bin/env bash
set -euo pipefail
out=d2-android-evidence
pkg=org.ignacio.aiagent
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
case_class=org.ecangi.agent.e2e.D2DailyWallClockAcceptanceTest
capture() {
  adb logcat -d -b crash -v threadtime > "$out/crash.log" || true
  adb logcat -d -v threadtime -s D2DailyWallClock:I > "$out/results.log" || true
  adb shell dumpsys alarm > "$out/last-alarm-state.log" || true
}
trap capture EXIT
instrument() {
  local method="$1"
  adb shell am instrument -w -r -e class "$case_class#$method" "$runner" | tr -d '\r' | tee "$out/$method.log"
  grep -Fx "INSTRUMENTATION_STATUS: test=$method" "$out/$method.log"
  grep -Fx 'INSTRUMENTATION_STATUS_CODE: 0' "$out/$method.log"
  grep -Fx 'OK (1 test)' "$out/$method.log"
}
gradle --no-daemon :app:installDebug :app:installDebugAndroidTest --stacktrace
adb shell settings put global auto_time 0
adb shell settings put global auto_time_zone 0
adb shell cmd alarm set-timezone Etc/UTC
test "$(adb shell getprop persist.sys.timezone | tr -d '\r\n')" = Etc/UTC
epoch() { adb shell date +%s | tr -d '\r\n'; }
set_clock() {
  local target="$1" actual
  adb shell cmd alarm set-time "$((target * 1000))"
  actual="$(epoch)"
  [[ "$actual" -ge "$target" && "$actual" -le "$((target + 5))" ]]
  printf 'target=%s observed=%s\n' "$target" "$actual" >> "$out/clock-changes.txt"
}
current="$(epoch)"
set_clock "$((current / 86400 * 86400 + 43220))"
instrument armOrdinaryDailySlot
adb exec-out run-as "$pkg" cat files/d2_daily_wall_clock_fixture.json > "$out/fixture.json"
read -r due id < <(python3 -c 'import sys,json; f=json.load(open(sys.argv[1])); print(f["due_epoch"], f["notification_id"])' "$out/fixture.json")
seen() {
  adb shell dumpsys notification | tr -d '\r' | awk -v pkg="$pkg" -v id="$id" '
    /NotificationRecord\(/ && index($0, "pkg=" pkg " ") && index($0, " id=" id " ") { print }
  '
}
await_post() {
  local deadline=$((SECONDS + 110)) record
  while true; do
    record="$(seen)"
    if [[ -n "$record" ]]; then printf '%s\n' "$record" > "$out/$1"; return; fi
    if (( SECONDS >= deadline )); then echo "Missing Android notification: $1" >&2; return 1; fi
    sleep 2
  done
}
await_post first-system-notification.log
instrument recordFirstDeliveryAndClearNotification
adb exec-out run-as "$pkg" cat files/d2_daily_wall_clock_fixture.json > "$out/first-delivery.json"
test -z "$(seen)"
before="$(epoch)"
[[ "$before" -ge "$due" ]]
set_clock "$((due - 20))"
adb shell dumpsys alarm > "$out/after-rollback-alarm-state.log"
deadline=$((SECONDS + 56))
while true; do
  record="$(seen)"
  if [[ -n "$record" ]]; then printf '%s\n' "$record" > "$out/unexpected-replay.log"; exit 1; fi
  if (( $(epoch) > due + 30 )); then break; fi
  if (( SECONDS >= deadline )); then echo 'Clock did not cross the repeated due time' >&2; exit 1; fi
  sleep 2
done
printf 'before=%s due=%s after=%s\n' "$before" "$due" "$(epoch)" > "$out/no-replay-observation.txt"
instrument repeatedMinuteHasNoDeliveryOrNewExecutionRecord
set_clock "$((due + 86400 - 20))"
await_post next-day-system-notification.log
instrument nextDateStillDelivers
