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


# Real process kill, after the instrumented SQLCipher transaction signals that uncommitted rows exist.
# The qemu check at the top prevents this from running on a real phone.
adb shell run-as "$pkg" rm -f cache/transfer-sigkill.ready
adb shell am instrument -w -e class org.ecangi.agent.e2e.MemoryTransferDeviceTest \
    -e transferPhase sigkill-write "$pkg.test/androidx.test.runner.AndroidJUnitRunner" > "$fixture/sigkill-write.log" 2>&1 &
instrument_pid=$!
ready_pid=""
for _ in $(seq 1 90); do
    ready_pid=$(adb exec-out run-as "$pkg" cat cache/transfer-sigkill.ready 2>/dev/null || true)
    [[ "$ready_pid" =~ ^[0-9]+$ ]] && break
    kill -0 "$instrument_pid" 2>/dev/null || { cat "$fixture/sigkill-write.log"; exit 1; }
    sleep 1
done
[[ "$ready_pid" =~ ^[0-9]+$ ]]
app_pid=$(adb shell pidof "$pkg" | tr -d '\r')
[[ " $app_pid " == *" $ready_pid "* ]]
echo "SIGKILL while SQLCipher transaction open (isolated emulator)"
adb shell run-as "$pkg" kill -9 "$ready_pid"
wait "$instrument_pid" || true
cat "$fixture/sigkill-write.log"
! grep -Fxq 'OK (1 test)' <(tr -d '\r' < "$fixture/sigkill-write.log")
[[ ! " $(adb shell pidof "$pkg" | tr -d '\r') " == *" $ready_pid "* ]]
phase sigkill-verify

# A separate, explicit Doze run after successful transfer and recovery: not a retry of any failed full-suite run.
adb shell am instrument -w -e class     'org.ecangi.agent.iaaa.schedule.ScheduleDeliveryAndroidTest#aReminderIsDeliveredByAndroidWhileThePhoneIsInDoze'     "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$fixture/doze.log"
grep -Fxq 'OK (1 test)' <(tr -d '\r' < "$fixture/doze.log")
