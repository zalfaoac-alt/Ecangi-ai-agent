#!/usr/bin/env bash
set -u
instrumentation_status=0
bash "$1" || instrumentation_status=$?
adb logcat -d -v threadtime -s EagleTeardownD1 EagleMuteApprovalProbe EagleD0Approval EagleApprovalProbe ActivityTaskManager TestRunner AndroidRuntime Choreographer WindowManager > blocker-probe.log || true
adb logcat -b crash -d -v threadtime > teardown-crash.log || true
adb logcat -d -v threadtime -s EagleFirstFailure EagleTeardownD1 AndroidRuntime TestRunner > first-failure.log || true
# Keep complete lines from the synthetic app/test process, not unrelated device logs.
adb logcat -d -b main -b system -b crash -v threadtime | awk '
    FNR == NR { if (/EagleTeardownD1: mode=.* stage=fixture-start/) pids[$3]=1; next }
    $3 in pids
' first-failure.log - > teardown-full-logcat.log || true
exit "$instrumentation_status"
