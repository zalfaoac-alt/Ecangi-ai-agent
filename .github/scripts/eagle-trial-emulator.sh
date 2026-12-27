#!/usr/bin/env bash
set -euo pipefail
stable=org.ignacio.aiagent
trial=org.ignacio.aiagent.trial
echo "sdk.dir=$ANDROID_HOME" > local.properties
mkdir -p trial-output
# As in emulator-run.sh: the on-screen keyboard stalls on the emulator, and no test needs it.
for ime in $(adb shell ime list -s | tr -d '\r'); do adb shell ime disable "$ime" || true; done
bash .github/scripts/reset-emulator-launcher.sh
gradle --no-daemon :app:assembleDebug --stacktrace
adb install app/build/outputs/apk/debug/app-debug.apk
adb shell "run-as $stable sh -c 'mkdir -p files && echo nav2-isolation-fixture > files/eagle-coexistence-proof'"
gradle --no-daemon :app:assembleDebug :app:connectedDebugAndroidTest -PeagleTrial=true \
  -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true --stacktrace
apk=app/build/outputs/apk/debug/app-debug.apk
tools="$ANDROID_HOME/build-tools/35.0.0"
test -f "$apk"
"$tools/aapt" dump badging "$apk" > trial-output/package.txt
grep -q "^package: name='$trial' " trial-output/package.txt
grep -qx "application-label:'Eagle Trial'" trial-output/package.txt
"$tools/apksigner" verify --verbose --print-certs "$apk" > trial-output/signature.txt
grep -q 'Verified using v2 scheme.*: true' trial-output/signature.txt
adb shell pm path "$stable" | grep -q '^package:'
installed="$(adb shell pm path "$trial" | tr -d '\r' | sed -n 's/^package://p')"
test -n "$installed"
local_sha="$(sha256sum "$apk" | cut -d' ' -f1)"
installed_sha="$(adb shell "run-as $trial sha256sum '$installed'" | tr -d '\r' | cut -d' ' -f1)"
test "$installed_sha" = "$local_sha"
adb shell "run-as $stable cat files/eagle-coexistence-proof" | tr -d '\r' | grep -qx 'nav2-isolation-fixture'
adb shell "run-as $trial sh -c 'test ! -e files/eagle-coexistence-proof'"
# Both package IDs installed, and the original file stayed in its own sandbox.
printf 'commit=%s\nstandard_id=%s\ntrial_id=%s\noriginal_file_unchanged=true\ntrial_sandbox_isolated=true\ninstalled_apk_matches=true\n' \
  "$GITHUB_SHA" "$stable" "$trial" > trial-output/coexistence.txt
cp "$apk" trial-output/Eagle-Trial.apk
printf '%s  Eagle-Trial.apk\n' "$local_sha" > trial-output/SHA256.txt
