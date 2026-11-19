#!/usr/bin/env bash
set -Eeuo pipefail
OUTPUT=next/build/reports/startup
mkdir -p "$OUTPUT"
capture_diagnostics() {
  adb logcat -d -v threadtime > "$OUTPUT/logcat.txt" 2>&1 || true
  adb shell dumpsys activity activities > "$OUTPUT/activity.txt" 2>&1 || true
  adb shell dumpsys package org.ignacio.aiagent.next > "$OUTPUT/package.txt" 2>&1 || true
  adb shell uiautomator dump /sdcard/ignacio-next-ui.xml > "$OUTPUT/ui-dump.txt" 2>&1 || true
  adb pull /sdcard/ignacio-next-ui.xml "$OUTPUT/ui.xml" >/dev/null 2>&1 || true
  grep -n -A 35 -B 3 -E 'FATAL EXCEPTION|Process: org.ignacio.aiagent.next|AndroidRuntime' "$OUTPUT/logcat.txt" | tail -150 || true
}
trap capture_diagnostics EXIT

APK=next/build/outputs/apk/debug/next-debug.apk
test -s "$APK" || { echo "APK missing"; exit 1; }
adb wait-for-device
adb install -r "$APK"
adb shell pm grant org.ignacio.aiagent.next android.permission.POST_NOTIFICATIONS || true
adb logcat -c
adb shell am force-stop org.ignacio.aiagent.next
adb shell am start -W -n org.ignacio.aiagent.next/org.ignacio.next.MainActivity

# Let Compose render the first conversation and its encrypted state.
sleep 7
PID="$(adb shell pidof org.ignacio.aiagent.next | tr -d '\r' || true)"
if [[ -z "$PID" ]]; then
  echo "FAIL: app process exited immediately after launch"; exit 1
fi
echo "App process running: $PID"
adb shell uiautomator dump /sdcard/ignacio-next-ui.xml >/dev/null
adb pull /sdcard/ignacio-next-ui.xml "$OUTPUT/first-ui.xml" >/dev/null
if ! grep -q "Ignacio Next" "$OUTPUT/first-ui.xml"; then
  echo "FAIL: main UI title was not rendered or not accessible"
  exit 1
fi
echo "First launch UI rendered"

# Repeat cold launch with encrypted conversation already persisted.
adb shell am force-stop org.ignacio.aiagent.next
adb shell am start -W -n org.ignacio.aiagent.next/org.ignacio.next.MainActivity
sleep 5
PID="$(adb shell pidof org.ignacio.aiagent.next | tr -d '\r' || true)"
if [[ -z "$PID" ]]; then
  echo "FAIL: process exited after persisted-state relaunch"; exit 1
fi
adb shell uiautomator dump /sdcard/ignacio-next-ui.xml >/dev/null
adb pull /sdcard/ignacio-next-ui.xml "$OUTPUT/relaunch-ui.xml" >/dev/null
grep -q "Ignacio Next" "$OUTPUT/relaunch-ui.xml" || {
  echo "FAIL: relaunch main UI not visible"; exit 1;
}
echo "PASS: initial Android 15 launch and persisted-data relaunch"
