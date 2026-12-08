#!/usr/bin/env bash
set -euo pipefail
out=d2-android-evidence
pkg=org.ignacio.aiagent
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
case_class=org.ecangi.agent.e2e.D2ScheduleRebootAcceptanceTest
capture() {
  adb logcat -d -b crash -v threadtime > "$out/reboot-crash.log" || true
  adb shell dumpsys alarm | grep -F "$pkg" > "$out/reboot-alarm-registry.log" || true
}
trap capture EXIT
instrument() {
  local method="$1"
  adb shell am instrument -w -r -e class "$case_class#$method" "$runner" | tr -d '\r' | tee "$out/reboot-$method.log"
  grep -Fx "INSTRUMENTATION_STATUS: test=$method" "$out/reboot-$method.log"
  grep -Fx 'INSTRUMENTATION_STATUS_CODE: 0' "$out/reboot-$method.log"
  grep -Fx 'OK (1 test)' "$out/reboot-$method.log"
}
instrument armBeforeReboot
adb exec-out run-as "$pkg" cat files/d2_reboot_test_fixture.json > "$out/reboot-fixture.json"
notification_id="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["notification_id"])' "$out/reboot-fixture.json")"
boot_before="$(adb shell cat /proc/sys/kernel/random/boot_id | tr -d '\r\n')"
test -n "$boot_before"
adb reboot
timeout 180 adb wait-for-device
deadline=$((SECONDS + 180))
while true; do
  boot_after="$(adb shell cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '\r\n' || true)"
  completed="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)"
  if [[ -n "$boot_after" && "$boot_before" != "$boot_after" && "$completed" == 1 ]]; then break; fi
  if (( SECONDS >= deadline )); then echo 'New Android boot did not complete' >&2; exit 1; fi
  sleep 2
done
printf 'boot_before=%s\nboot_after=%s\n' "$boot_before" "$boot_after" > "$out/reboot-identities.txt"
adb shell wm dismiss-keyguard
# Observe the actual OS notification without starting an activity, instrumentation,
# or sending a broadcast to the app after reboot.
deadline=$((SECONDS + 260))
notification_seen() {
  adb shell dumpsys notification | tr -d '\r' | awk -v pkg="$pkg" -v id="$notification_id" '
    index($0, "NotificationRecord(") && index($0, "pkg=" pkg " ") && index($0, " id=" id " ") { print }
  '
}
while true; do
  evidence="$(notification_seen)"
  if [[ -n "$evidence" ]]; then
    printf '%s\n' "$evidence" > "$out/reboot-notification-before-verifier.log"
    break
  fi
  if (( SECONDS >= deadline )); then echo 'No Android notification observed before reopening the app' >&2; exit 1; fi
  sleep 2
done
instrument inspectAfterHostObservedNotification
