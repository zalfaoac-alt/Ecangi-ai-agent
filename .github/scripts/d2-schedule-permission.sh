#!/usr/bin/env bash
set -euo pipefail
out=d2-android-evidence
pkg=org.ignacio.aiagent
method=platformAlarmWithDeniedNotificationPermissionPersistsMissedUntilAcknowledged
trap 'adb logcat -d -b crash -v threadtime > "$out/permission-crash.log" || true; adb shell dumpsys alarm | grep -F "$pkg" > "$out/permission-alarm-registry.log" || true' EXIT
gradle --no-daemon :app:installDebug :app:installDebugAndroidTest --stacktrace
adb shell pm revoke "$pkg" android.permission.POST_NOTIFICATIONS
adb shell dumpsys package "$pkg" | grep -F 'android.permission.POST_NOTIFICATIONS: granted=false' > "$out/permission-before.log"
adb shell am instrument -w -r -e class "org.ecangi.agent.e2e.D2SchedulePermissionAcceptanceTest#$method" \
  "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$out/permission-instrumentation.log"
grep -Fx "INSTRUMENTATION_STATUS: test=$method" "$out/permission-instrumentation.log"
grep -Fx 'INSTRUMENTATION_STATUS_CODE: 0' "$out/permission-instrumentation.log"
grep -Fx 'OK (1 test)' "$out/permission-instrumentation.log"
