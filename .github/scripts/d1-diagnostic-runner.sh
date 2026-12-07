#!/usr/bin/env bash
set -u
instrumentation_status=0
bash "$1" || instrumentation_status=$?
adb logcat -d -v threadtime -s EagleDraftProbe EagleApprovalD1 EagleD0Approval EagleApprovalProbe ActivityTaskManager TestRunner AndroidRuntime Choreographer WindowManager > blocker-probe.log || true
exit "$instrumentation_status"
