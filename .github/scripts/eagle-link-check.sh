#!/usr/bin/env bash
set -euo pipefail
new=org.ignacio.aiagent.preview
adb install link.apk
adb logcat -c
adb shell monkey -p "$new" -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 20
adb shell pidof "$new"
if adb logcat -d | grep -A12 'FATAL EXCEPTION'; then exit 1; fi
adb shell "run-as $new sh -c 'echo kept > files/p'"
adb install -r apks/Eagle-New.apk
adb install -r link.apk
adb shell "run-as $new cat files/p" | grep -q kept
echo "RESULT link file installs, opens, and exchanges with the tested file keeping data"
