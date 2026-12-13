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
# The disposable Google APIs emulator can retain a Pixel Launcher boot ANR modal.
# Reset only that launcher before E2E; never hide ANRs or stop Eagle.
if [ "${GITHUB_REF_NAME:-}" = "phase-morning-2" ]; then
  adb shell am force-stop --user 0 com.google.android.apps.nexuslauncher || exit 1
fi
test_scope=()
if [ "${GITHUB_REF_NAME:-}" = "phase-health-report-dot" ] || [ "${GITHUB_REF_NAME:-}" = "phase-morning" ] || [ "${GITHUB_REF_NAME:-}" = "phase-morning-2" ]; then
  test_scope+=("-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.HealthReportAcceptanceTest")
fi
gradle --no-daemon :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true "${test_scope[@]}" --stacktrace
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
