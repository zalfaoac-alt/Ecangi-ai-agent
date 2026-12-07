#!/usr/bin/env bash
set -euo pipefail
package=org.ignacio.aiagent
base=org.ecangi.agent.e2e
result=0
gradle --no-daemon :app:connectedDebugAndroidTest \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true \
  "-Pandroid.testInstrumentationRunnerArguments.class=$base.D5PresentationAcceptanceTest,$base.D5HistoryLocaleAcceptanceTest,$base.D5DeviceLayoutAcceptanceTest,$base.EagleVisualHomeAcceptanceTest,$base.ChatNavigationAcceptanceTest" \
  --stacktrace || result=$?
adb logcat -d -b crash -v threadtime > d5-evidence/crash.log || true
mkdir -p d5-evidence/screenshots
adb pull "/sdcard/Android/data/$package/files/ignacio-ui-screenshots/." d5-evidence/screenshots || true
exit "$result"
