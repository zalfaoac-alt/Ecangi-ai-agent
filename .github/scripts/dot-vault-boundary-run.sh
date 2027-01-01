#!/usr/bin/env bash
set -u
echo "sdk.dir=$ANDROID_HOME" > local.properties
df -h / ; adb shell df -h /data || true
# Root cause of the intermittent UI timeouts and the Compose detach crash on the emulator: the soft-keyboard (IME)
# insets animation stalls there (logcat: FrameTracker "force finish ... IME_INSETS_*", one held 38 s), so Compose never
# becomes idle and clicks land on a moving layout. No test needs the on-screen keyboard (text is entered through
# Compose semantics), so every input method is disabled for the test run.
for ime in $(adb shell ime list -s | tr -d '\r'); do adb shell ime disable "$ime" || true; done
# Older Androids switch their last keyboard on again; the whole app is then switched off for this run.
for ime in $(adb shell ime list -s | tr -d '\r'); do adb shell pm disable-user --user 0 "${ime%%/*}" || true; done
adb shell ime list -s || true
bash .github/scripts/reset-emulator-launcher.sh || exit 1
test_scope=("-Pandroid.testInstrumentationRunnerArguments.listener=org.ecangi.agent.e2e.VaultBoundaryListener")
if [ "${GITHUB_REF_NAME:-}" = "phase-health-report-dot" ] || [ "${GITHUB_REF_NAME:-}" = "phase-morning" ] || [ "${GITHUB_REF_NAME:-}" = "phase-morning-2" ]; then
  test_scope+=("-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.HealthReportAcceptanceTest")
fi
only="${EAGLE_TEST_ONLY:-}"
if [ -n "$only" ]; then
  [[ "$only" =~ ^[A-Za-z0-9_.,]+$ ]] || { echo 'EAGLE_TEST_ONLY takes class names only' >&2; exit 1; }
  echo "A look at $only alone: this run accepts nothing."
  test_scope+=("-Pandroid.testInstrumentationRunnerArguments.class=$only")
fi
# The new destructive synthetic usage-recovery fixture is executed separately on a fresh
# emulator on this exact candidate, not mixed with the original full-suite state.
if [ "${EAGLE_ISOLATE_USAGE_COMPOSITE:-}" = "1" ]; then
  [ -z "$only" ] || { echo 'isolation flag is for the original full suite only' >&2; exit 1; }
  excluded="org.ecangi.agent.e2e.UsageCompositeRestoreDeviceTest"
  if [ "${EAGLE_ISOLATE_USAGE_KEY:-}" = "1" ]; then
    excluded="$excluded,org.ecangi.agent.e2e.UsageKeyIsolationDeviceTest"
    echo 'Synthetic usage-key witness runs in its own mandatory fresh emulator job on same SHA.'
  fi
  if [ "${EAGLE_ISOLATE_G02:-}" = "1" ]; then
    excluded="$excluded,org.ecangi.agent.e2e.OperationalHarmonyJourneyDeviceTest"
    echo 'G02 fresh-emulator journey is mandatory in its separately isolated exact-SHA job.'
  fi
  test_scope+=("-Pandroid.testInstrumentationRunnerArguments.notClass=$excluded")
  echo 'New composite test runs in its own mandatory fresh emulator job on same SHA.'
fi
stop_log=$(mktemp)
export EAGLE_TEST_API="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
adb logcat -v threadtime > "$stop_log" &
stop_log_pid=$!
gradle --no-daemon :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true "${test_scope[@]}" --stacktrace
test_status=$?
kill "$stop_log_pid" 2>/dev/null || true
wait "$stop_log_pid" 2>/dev/null || true
python3 .github/scripts/collect-stop-evidence.py "$stop_log" \
  app/build/outputs/androidTest-results/connected/ emulator-evidence/stop-regression \
  || echo 'Stop evidence collection did not complete' >&2
[ "$test_status" -eq 0 ] || python3 .github/scripts/failure_log.py "$stop_log" app/build/outputs/androidTest-results/connected || true
grep -F "EAGLE_VAULT_BOUNDARY" "$stop_log" || true
rm -f "$stop_log"
# The two gate versions: every phone test that a requirement names must have run and passed here.
if [ "$test_status" -eq 0 ] && [ -z "$only" ] && [ "$EAGLE_TEST_API" -ge 34 ]; then
  python3 .github/scripts/requirement_evidence.py android app/build/outputs/androidTest-results/connected --api "$EAGLE_TEST_API" || test_status=1
fi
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
