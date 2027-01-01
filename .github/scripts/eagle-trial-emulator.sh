#!/usr/bin/env bash
# The exact file the owner gets: installed beside his other Eagle, opened as he opens it, and tried on its key journeys.
set -euo pipefail
stable=org.ignacio.aiagent
new=org.ignacio.aiagent.preview
apk=apks/Eagle-New.apk
for ime in $(adb shell ime list -s | tr -d '\r'); do adb shell ime disable "$ime" || true; done
bash .github/scripts/reset-emulator-launcher.sh
adb install apks/Eagle-standard.apk
adb shell "run-as $stable sh -c 'mkdir -p files && echo fixture > files/eagle-coexistence-proof'"
# The owner already has the earlier Eagle New: the new file goes over it and must keep what is inside.
curl -fsSL --retry 3 -o earlier.apk https://raw.githubusercontent.com/zalfaoac-alt/Ecangi-ai-agent/download/eagle-new/Eagle-New.apk
echo "5dac35142aea8a8b6ad4ee543a452d7e01192a02194caec14c74efdbe4417cee  earlier.apk" | sha256sum -c
adb install earlier.apk
adb shell monkey -p "$new" -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 15
adb shell "run-as $new sh -c 'echo kept > files/earlier-proof'"
adb install -r "$apk"
adb shell "run-as $new cat files/earlier-proof" | tr -d '\r' | grep -qx kept
adb shell dumpsys package "$new" | grep 'versionName=EAGLE-BASE-1+10-'
echo "RESULT went over the earlier Eagle New and kept its data"
adb logcat -c
adb shell monkey -p "$new" -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 20
adb shell pidof "$new"
if adb logcat -d | grep -A12 'FATAL EXCEPTION'; then echo 'It crashed at its first start' >&2; exit 1; fi
echo "RESULT first start: open, no crash"
adb install apks/Eagle-New-androidTest.apk
p=org.ecangi.agent.e2e
classes=$(printf "$p.%s," EagleVisualHomeAcceptanceTest ChatEndToEndTest ModulesEndToEndTest CommitmentAcceptanceTest \
  EagleVaultDeviceTest BackupExtrasDeviceTest BackgroundSeamsDeviceTest NoticePlacesAcceptanceTest FileHandOverDeviceTest \
  DeviceApprovalContractsTest)
for c in $(echo "${classes%,}" | tr ',' ' '); do find app/src/androidTest -name "${c##*.}.kt" | grep -q . || { echo "no $c"; exit 1; }; done
adb shell am instrument -w -e class "${classes%,}" "$new.test/androidx.test.runner.AndroidJUnitRunner" | tee trial-tests.txt
grep -Eq '^OK \([1-9][0-9]* tests?\)' trial-tests.txt
# Put again over itself: an update keeps what is inside.
adb shell "run-as $new sh -c 'echo kept > files/update-proof'"
adb install -r "$apk"
adb shell "run-as $new cat files/update-proof" | tr -d '\r' | grep -qx kept
installed="$(adb shell pm path "$new" | tr -d '\r' | sed -n 's/^package://p')"
test "$(adb shell "run-as $new sha256sum '$installed'" | tr -d '\r' | cut -d' ' -f1)" = "$(sha256sum "$apk" | cut -d' ' -f1)"
adb shell "run-as $stable cat files/eagle-coexistence-proof" | tr -d '\r' | grep -qx fixture
adb shell "run-as $new sh -c 'test ! -e files/eagle-coexistence-proof'"
echo "RESULT both installed, the other Eagle's file unchanged, update keeps data, installed file = delivered file"
