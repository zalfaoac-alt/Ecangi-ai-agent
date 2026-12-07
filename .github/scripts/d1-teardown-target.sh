#!/usr/bin/env bash
set -euo pipefail
mode="${EAGLE_TEARDOWN_MODE:?}"
case "$mode" in mute|control) ;; *) exit 2 ;; esac
echo "sdk.dir=$ANDROID_HOME" > local.properties
# Verify test compilation before either diagnostic path is allowed to run.
gradle --no-daemon :app:compileDebugAndroidTestKotlin -PeagleTrial=true --stacktrace
gradle --no-daemon :app:connectedDebugAndroidTest -PeagleTrial=true \
  "-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.PlatformApprovalTeardownProbeTest#realApprovalDialogOffersMuteWithoutApprovingDismissingOrWriting" \
  "-Pandroid.testInstrumentationRunnerArguments.eagleTeardownMode=$mode" --stacktrace
