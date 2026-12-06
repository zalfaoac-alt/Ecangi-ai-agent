#!/usr/bin/env bash
set -eu
echo "sdk.dir=$ANDROID_HOME" > local.properties
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
mkdir -p ui-evidence
adb logcat -c || true
result=0
gradle --no-daemon :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true -Pandroid.testInstrumentationRunnerArguments.class=org.ecangi.agent.e2e.RemediationStartupStopTest,org.ecangi.agent.e2e.AlarmAuthorizationAcceptanceTest,org.ecangi.agent.e2e.LiveWorkspaceAcceptanceTest,org.ecangi.agent.e2e.ApprovalTraceAcceptanceTest,org.ecangi.agent.iaaa.photos.PhotoDestinationAndroidTest,org.ecangi.agent.e2e.DeepMemoryFailedWriteTest,org.ecangi.agent.iaaa.execution.TaskDispatchAndroidTest,org.ecangi.agent.e2e.EagleVisualHomeAcceptanceTest,org.ecangi.agent.e2e.PersistentTaskVisibilityAcceptanceTest,org.ecangi.agent.e2e.VoiceOutputMuteAcceptanceTest,org.ecangi.agent.e2e.RichAnswerBadgeAcceptanceTest,org.ecangi.agent.e2e.ChatEndToEndTest#researchAnswerShowsCitationAndLabelsOnlyUnsupportedNumber,org.ecangi.agent.e2e.ChatEndToEndTest#richAnswerDrawsTableBoldAndFlagsEachStatement,org.ecangi.agent.e2e.ChatEndToEndTest#temporaryDraftCannotCreateADurableBackgroundTask,org.ecangi.agent.e2e.ChatEndToEndTest#unsentDraftSurvivesRecreationWithoutMakingPrivateChatDurable,org.ecangi.agent.e2e.ChatEndToEndTest#failedDeepResearchDoesNotSilentlySendOrSaveARegularAnswer,org.ecangi.agent.e2e.ChatEndToEndTest#unattendedTurnDoesNotSendForegroundHistoryOrOfferPrivateTools,org.ecangi.agent.e2e.ChatEndToEndTest#memoryDeletionRejectsStalePreviewAndFreshReviewMovesExactRecords,org.ecangi.agent.e2e.ChatEndToEndTest#attachmentTextReachesOnlyTheApprovedPrimaryProviderBoundary,org.ecangi.agent.e2e.ChatEndToEndTest#stopDuringPendingModelRequestNeverShowsLaterAnswer,org.ecangi.agent.e2e.ChatTrashAcceptanceTest#historyRenameIsVerifiedAndCannotOverwriteAKeyUnavailableStore --stacktrace || result=$?
adb pull /sdcard/Android/data/org.ignacio.aiagent/files/ignacio-ui-screenshots ui-evidence/ || true
adb logcat -d -v threadtime -s EagleTaskUi > ui-evidence/task-ui.log || true
adb logcat -d -v threadtime -s EagleApprovalProbe > ui-evidence/approval-probe.log || true
if [ "$result" -ne 0 ]; then
  # Synthetic acceptance only: retain Android lifecycle and test timing.
  adb logcat -d -v threadtime -s ActivityTaskManager ActivityManager AndroidRuntime TestRunner EagleTestEvidence > ui-evidence/android-lifecycle.log || true
fi
exit "$result"
