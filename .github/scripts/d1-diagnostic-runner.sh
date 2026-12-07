#!/usr/bin/env bash
set -u
instrumentation_status=0
bash "$1" || instrumentation_status=$?
adb logcat -d -v threadtime -s EagleTeardownD1 EagleMuteApprovalProbe EagleD0Approval EagleApprovalProbe ActivityTaskManager TestRunner AndroidRuntime Choreographer WindowManager > blocker-probe.log || true
adb logcat -b crash -d -v threadtime > teardown-crash.log || true
exit "$instrumentation_status"
