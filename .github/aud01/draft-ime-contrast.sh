#!/usr/bin/env bash
set -euo pipefail
mode="$1"
echo "sdk.dir=$ANDROID_HOME" > local.properties
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
adb shell settings put secure show_ime_with_hard_keyboard "$mode"
test "$(adb shell settings get secure show_ime_with_hard_keyboard | tr -d '\r')" = "$mode"
adb shell settings get secure default_input_method > d2-android-evidence/ime-default.txt
printf '%s\n' "$mode" > d2-android-evidence/ime-setting.txt
adb logcat -c
trap 'adb logcat -d -v threadtime -s EagleDraftWriter:I TestRunner:I ImeTracker:I InputMethodManager:D ActivityThread:I > d2-android-evidence/ime-contrast.log || true' EXIT
gradle --no-daemon :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true '-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.ChatEndToEndTest#unsentDraftSurvivesRecreationWithoutMakingPrivateChatDurable' --stacktrace
