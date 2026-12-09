#!/usr/bin/env bash
set -euo pipefail
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
adb shell settings get secure default_input_method > d2-android-evidence/ime-default.txt
adb logcat -c
trap 'adb logcat -d -v threadtime -s EagleDraftSequence:I EagleDraftEditor:I EagleDraftWriter:I TestRunner:I ImeTracker:I InputMethodManager:D ActivityThread:I > d2-android-evidence/draft-ime-sequence.log || true' EXIT
gradle --no-daemon :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true '-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.D2Aud01DraftImeRequestSequenceTest#privateDraftSurvivesShowHideRequestsThenRecreation' --stacktrace
