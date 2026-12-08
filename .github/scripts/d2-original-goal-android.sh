#!/usr/bin/env bash
set -euo pipefail
result=0
gradle --no-daemon :app:connectedDebugAndroidTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  -Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.D2OriginalGoalOperationAcceptanceTest \
  --stacktrace || result=$?
adb logcat -d -b crash -v threadtime > d2-android-evidence/crash.log || true
adb pull /sdcard/Android/data/org.ignacio.aiagent/files/ignacio-ui-screenshots/. d2-android-evidence/screenshots || true
exit "$result"
