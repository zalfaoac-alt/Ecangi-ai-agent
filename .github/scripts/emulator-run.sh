#!/usr/bin/env bash
set -u
echo "sdk.dir=$ANDROID_HOME" > local.properties
df -h / ; adb shell df -h /data || true
gradle --no-daemon :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true -Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.LiveWorkspaceAcceptanceTest,org.ecangi.agent.e2e.VoiceOutputMuteAcceptanceTest,org.ecangi.agent.e2e.ApprovalTraceAcceptanceTest --stacktrace
test_status=$?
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
