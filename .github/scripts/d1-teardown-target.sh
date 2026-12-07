#!/usr/bin/env bash
set -euo pipefail
mode="${EAGLE_TEARDOWN_MODE:?}"
case "$mode" in mute|control) ;; *) exit 2 ;; esac
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle --no-daemon :app:connectedDebugAndroidTest -PeagleTrial=true \
  "-Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.VoiceOutputMuteAcceptanceTest#realApprovalDialogOffersMuteWithoutApprovingDismissingOrWriting" \
  "-Pandroid.testInstrumentationRunnerArguments.eagleTeardownMode=$mode" --stacktrace
