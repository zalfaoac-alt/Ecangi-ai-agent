#!/usr/bin/env bash
set -euo pipefail
package=org.ignacio.aiagent
new_apk=app/build/outputs/apk/debug/app-debug.apk
probe=eagle-nav2-data-preserved
gradle --no-daemon :app:assembleDebug --stacktrace
adb install before-upgrade-app/app-debug.apk
adb shell dumpsys package "$package" | grep -E 'versionName=minimal-recovery-1[[:space:]]*$'
adb shell "run-as $package sh -c 'mkdir -p files; printf %s $probe > files/eagle-nav2-upgrade-probe'"
test "$(adb shell run-as "$package" cat files/eagle-nav2-upgrade-probe | tr -d '\r')" = "$probe"
adb install -r "$new_apk"
adb shell dumpsys package "$package" | grep -F 'versionName=minimal-recovery-1-nav2'
test "$(adb shell run-as "$package" cat files/eagle-nav2-upgrade-probe | tr -d '\r')" = "$probe"
mkdir -p wayfinding-upgrade-proof
cp "$new_apk" wayfinding-upgrade-proof/EAGLE-NAV2.apk
(
  cd wayfinding-upgrade-proof
  sha256sum EAGLE-NAV2.apk | tee SHA256SUMS
  printf 'Package: %s\nVersion: minimal-recovery-1-nav2\nPrior app replaced with adb install -r; synthetic app data preserved.\n' "$package" > upgrade.txt
)
