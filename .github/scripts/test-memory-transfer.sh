#!/usr/bin/env bash
set -euo pipefail
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
trial=${EAGLE_TRIAL:-false}
pkg=org.ignacio.aiagent
if [[ "$trial" == true ]]; then pkg=org.ignacio.aiagent.trial; fi
fixture=$(mktemp -d)
trap 'rm -rf "$fixture"' EXIT
gradle --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest -PeagleTrial="$trial"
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
if grep -Fxq 'OK (1 test)' <(tr -d '\r' < "$fixture/sigkill-write.log"); then exit 1; fi
[[ ! " $(adb shell pidof "$pkg" | tr -d '\r') " == *" $ready_pid "* ]]
phase sigkill-verify

# A separate, explicit Doze run after successful transfer and recovery: not a retry of any failed full-suite run.
adb shell am instrument -w -e class     'org.ecangi.agent.iaaa.schedule.ScheduleDeliveryAndroidTest#aReminderIsDeliveredByAndroidWhileThePhoneIsInDoze'     "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$fixture/doze.log"
grep -Fxq 'OK (1 test)' <(tr -d '\r' < "$fixture/doze.log")

# The owner's recovery cases, each phase in its own app process on this isolated emulator.
recover() {
    adb shell am force-stop "$pkg"
    adb shell am instrument -w -e class org.ecangi.agent.e2e.MemoryRecoveryDeviceTest \
        -e recoveryPhase "$1" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$fixture/recovery-$1.log"
    grep -Fxq 'OK (1 test)' <(tr -d '\r' < "$fixture/recovery-$1.log")
}
adb uninstall "$pkg.test"; adb uninstall "$pkg"; install_pair
recover enroll
carried="recovery-copy.eagle recovery-expected.json recovery-code-1 recovery-code-2"
for file in $carried; do adb exec-out run-as "$pkg" cat "cache/$file" > "$fixture/$file"; test -s "$fixture/$file"; done
# Another phone, as far as the memory can tell: app, data, key and settings are gone.
adb uninstall "$pkg.test"; adb uninstall "$pkg"; install_pair
for file in $carried; do
    adb shell -T run-as "$pkg" mkdir -p cache
    adb shell -T "run-as $pkg sh -c 'cat > cache/$file'" < "$fixture/$file"
done
recover restore
recover concurrent
recover same

# The phone's own lock is Eagle's only lock: set, change and remove it, and memory stays.
adb shell locksettings set-pin 1234; recover same
adb shell locksettings set-pin --old 1234 5678; recover same
adb shell locksettings clear --old 5678; recover same

# Killed again and again while a backup is being written.
for round in 1 2 3; do
    adb shell run-as "$pkg" rm -f cache/recovery-kill.ready
    adb shell am instrument -w -e class org.ecangi.agent.e2e.MemoryRecoveryDeviceTest \
        -e recoveryPhase backup-kill "$pkg.test/androidx.test.runner.AndroidJUnitRunner" > "$fixture/kill-$round.log" 2>&1 &
    instrument_pid=$!
    victim=""
    for _ in $(seq 1 60); do
        victim=$(adb exec-out run-as "$pkg" cat cache/recovery-kill.ready 2>/dev/null || true)
        [[ "$victim" =~ ^[0-9]+$ ]] && break
        sleep 1
    done
    [[ "$victim" =~ ^[0-9]+$ ]]
    sleep "$round.$((round * 3))"
    adb shell run-as "$pkg" kill -9 "$victim"
    wait "$instrument_pid" || true
    if grep -Fxq 'OK (1 test)' <(tr -d '\r' < "$fixture/kill-$round.log"); then exit 1; fi
    recover backup-after-kill
done

# Android loses the memory key: nothing sealed can be opened, and memory still comes back.
recover lose-key
recover prepare
recover restore-from-phone

# MR-01: the app is killed at each step of the preparation and of the restore after it. Each round loses the key again.
# The process kills itself with SIGKILL at an exact point, so the round is the same every time.
die() {
    adb shell am force-stop "$pkg"
    adb shell am instrument -w -e class org.ecangi.agent.e2e.MemoryRecoveryDeviceTest \
        -e recoveryPhase "$1" -e recoveryPoint "$2" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" \
        | tee "$fixture/$1-$2.log" || true
    if grep -Fxq 'OK (1 test)' <(tr -d '\r' < "$fixture/$1-$2.log"); then exit 1; fi
    [[ "$(adb exec-out run-as "$pkg" cat cache/recovery-died)" == "${2//_/ }" ]]
}
# The list has its own descriptor: adb reads standard input and would swallow the remaining rounds.
rounds=0
while read -r -u 3 preparing restoring; do
    echo "MR-01 round: killed at $preparing while preparing, then at $restoring while restoring"
    recover lose-key
    die die-preparing "$preparing"
    recover after-death
    die die-restoring "$restoring"
    recover recovered
    recover same
    rounds=$((rounds + 1))
done 3<<'ROUNDS'
files:1 facts
no-backup:1 conversations
databases:1 explicit_notes
ring ledgers_and_settings
key applied
new-key verified
new-key committed
ROUNDS
[[ "$rounds" == 7 ]]
echo "MR-01: all $rounds rounds recovered"
