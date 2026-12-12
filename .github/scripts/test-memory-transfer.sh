#!/usr/bin/env bash
set -euo pipefail
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
pkg=org.ignacio.aiagent
fixture=$(mktemp -d)
trap 'rm -rf "$fixture"' EXIT
gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest
install_pair() {
    adb install -r app/build/outputs/apk/debug/app-debug.apk
    adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
}
phase() {
    adb shell am instrument -w -e class org.ecangi.agent.e2e.MemoryTransferDeviceTest \
        -e transferPhase "$1" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$fixture/$1.log"
    grep -Fxq 'OK (1 test)' <(tr -d '\r' < "$fixture/$1.log")
}
install_pair
adb shell am instrument -w -e class org.ecangi.agent.e2e.PhoneTransferControlsTest \
    "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$fixture/ui.log"
grep -Fxq 'OK (2 tests)' <(tr -d '\r' < "$fixture/ui.log")
phase export
for file in transfer-fixture.eagle previous-device.probe; do
    adb exec-out run-as "$pkg" cat "cache/$file" > "$fixture/$file"
    test -s "$fixture/$file"
done
adb uninstall "$pkg.test"
adb uninstall "$pkg"
install_pair
for file in transfer-fixture.eagle previous-device.probe; do
    adb shell -T run-as "$pkg" mkdir -p cache
    adb shell -T "run-as $pkg sh -c 'cat > cache/$file'" < "$fixture/$file"
done
phase restore
