#!/usr/bin/env bash
set -eu
# Only on a disposable test emulator. The launcher is not the app under test.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
launcher=com.google.android.apps.nexuslauncher
packages="$(adb shell pm list packages "$launcher" | tr -d '\r')"
if grep -Fxq "package:$launcher" <<< "$packages"; then
    adb shell am force-stop --user 0 "$launcher"
fi
