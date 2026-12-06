"""Fail closed on missing or skipped required JUnit evidence for remediation builds."""
import argparse
from collections import Counter
from pathlib import Path
import sys
from xml.etree import ElementTree as ET


EXAM = ("org.ecangi.agent.exam.EagleExamTest", "realAgentAgainstTheSpecification")
UNIT_REQUIRED = {
    ("org.ecangi.agent.iaaa.screen.ScreenPolicyTest", "stoppedRequestCannotEnterItsBodyAndResumeAllowsNewWork"),
    ("org.ecangi.agent.iaaa.screen.ScreenTargetFreshnessTest", "typingCannotReuseAnElementFromAnotherWindowOrPackage"),
    ("org.ecangi.agent.iaaa.screen.ScreenTargetFreshnessTest", "navigationNeverDispatchesAgainstAChangedProtectedOrStoppedWindow"),
    ("org.ecangi.agent.cleanv2.ModelAttachmentConsentTest", "preparedAttachmentDoesNotPassWithoutSeparateConsentForItsExactText"),
    ("org.ecangi.agent.cleanv2.ModelAttachmentConsentTest", "deniedAndOverlongAttachmentTextNeverBecomesAnApprovedPayload"),
    ("org.ecangi.agent.iaaa.phone.PhoneIntentsTest", "historicalAlarmTextNeverAuthorizesAnUnboundAcknowledgment"),
    ("org.ecangi.agent.iaaa.deepmemory.MemoryRestoreJournalTest", "restoreCarriesFactsSummariesAndProjectsThroughARealFileRetry"),
    ("org.ecangi.agent.iaaa.photos.PhotoVisionApprovalTest", "actualApprovalNamesDestinationAndDenialSendsNothing"),
    ("org.ecangi.agent.iaaa.photos.PhotoVisionApprovalTest", "attachmentApprovalBindsExactBytesDestinationAndArtifactAndNeverReusesDenial"),
}
UNIT_REQUIRED.update({
    ("org.ecangi.agent.iaaa.BackgroundTaskWorkerTest", "globalStopBeforeStartKeepsQueuedResearchUndispatched"),
    ("org.ecangi.agent.iaaa.BackgroundTaskWorkerTest", "globalStopRejectsLateCheckpointEvenAfterImmediateResume"),
    ("org.ecangi.agent.iaaa.execution.TaskRunnerTest", "aNonCooperativeLateReceiptCannotTurnCancelledWorkIntoSuccess"),
    ("org.ecangi.agent.iaaa.governance.ActionGateTest", "quotationAndExplicitNegationNeverGrantScreenControl"),
    ("org.ecangi.agent.iaaa.ActionPolicyTest", "aNegatedQuotedOrDescribedMemoryCommandIsNotConsent"),
    ("org.ecangi.agent.cleanv2.SessionToolApprovalTest", "expiredSaveApprovalLeavesNoFileAndNoVerifiedReceipt"),
    ("org.ecangi.agent.iaaa.IAAACoreTest", "aRawDirectRegistrationCannotBypassTheScreenActionGate"),
    ("org.ecangi.agent.iaaa.screen.ScreenModuleTest", "screenMutationsCannotBeOfferedAsReadOnlyTools"),
    ("org.ecangi.agent.iaaa.IAAACoreTest", "projectListCannotDispatchDerivedSearchWithoutConsent"),
    ("org.ecangi.agent.iaaa.IAAACoreTest", "privateHistoryAndMemoryCannotDispatchDerivedSearchBeforeAnyToolRead"),
    ("org.ecangi.agent.iaaa.IAAACoreTest", "factualCorrectionAfterResearchHistoryRequiresTools"),
    ("org.ecangi.agent.iaaa.ActionPolicyTest", "onlyTheExactExplicitOwnerQueryCanBypassPrivateContextApproval"),
    ("org.ecangi.agent.cleanv2.SessionToolApprovalExpiryTest", "backgroundAndClosedSurfacesCannotAuthorizeAQueuedOrStaleDecision"),
    ("org.ecangi.agent.iaaa.screen.OverlayApprovalHandoffTest", "realDenialsProvideAFreshForegroundHandoffWithoutClaimingAllEffectsWereAborted"),
    ("org.ecangi.agent.iaaa.GeminiFallbackProviderTest", "privateAttachmentsMemoryAndEchoedToolResultsNeverReachFallbackTransport"),
    ("org.ecangi.agent.iaaa.tools.MemoryToolsTest", "sameKeyAddedDuringReviewRejectsAllAndDoesNotTouchTrash"),
    ("org.ecangi.agent.iaaa.tools.MemoryToolsTest", "disappearanceDuringReviewDoesNotPartiallyDeleteRemainingMatches"),
    ("org.ecangi.agent.iaaa.tools.MemoryToolsTest", "changedArgumentsAndOldDecisionNeverAuthorizeAnotherDeletion"),
})
UNIT_REQUIRED.update({
    ("org.ecangi.agent.iaaa.screen.ScreenActivitySignalTest", "activeAndRecentAreDistinctAndExpireWithoutClaimingSuccess"),
    ("org.ecangi.agent.iaaa.screen.ScreenActivitySignalTest", "switchingAppAndStoppingHideTheMarkerAndIgnoreLateFinish"),
    ("org.ecangi.agent.iaaa.screen.ScreenActivitySignalTest", "lateCompletionCannotEndNewWorkAndLostCallbackCannotKeepTheLightOn"),
    ("org.ecangi.agent.iaaa.screen.ScreenActivityLightTest", "aLightIsNeverInteractive"),
    ("org.ecangi.agent.iaaa.screen.ScreenActivitySignalTest", "abandonedSwipeCannotLeaveARecentCueOrClearNewerWork"),
})
UNIT_REQUIRED.update({
    ("org.ecangi.agent.cleanv2.ApprovalVoiceNoticeTest", "pendingIsSpokenOnceAndClearStopsOnlyTheNotice"),
    ("org.ecangi.agent.cleanv2.ApprovalVoiceNoticeTest", "mutedOrInactiveRequestsNeverReplayWhenEnabled"),
    ("org.ecangi.agent.cleanv2.ApprovalVoiceNoticeTest", "staleCompletionCannotClearTheNewNotice"),
    ("org.ecangi.agent.cleanv2.ApprovalVoiceNoticeTest", "finishingTheCueCannotStopTheFollowingAnswer"),
})
UNIT_REQUIRED.update({
    ("org.ecangi.agent.cleanv2.components.ComposerActionDockTest", "approvalAllowsEndingVoiceButBlocksNewDockWork"),
    ("org.ecangi.agent.cleanv2.components.ComposerActionDockTest", "busyConversationDoesNotBlockOpeningTasksOrStoppingVoice"),
    ("org.ecangi.agent.cleanv2.components.ComposerActionDockTest", "idleDockAllowsEachEntryPoint"),
})

UNIT_REQUIRED.update({
    ("org.ecangi.agent.iaaa.cite.AnswerVerificationTest", "genuineCurrentCitationCanMatchButTheSameQuantityCannotSupportADifferentClaim"),
    ("org.ecangi.agent.iaaa.cite.AnswerVerificationTest", "truncatedReboundConflictingAndNoncurrentReadsNeverConferPositiveStatus"),
    ("org.ecangi.agent.iaaa.cite.AnswerVerificationTest", "qualitativeResearchIsNotPlainAndAnOlderOrChangedHistoryBadgeCannotBeRestored"),
    ("org.ecangi.agent.iaaa.cite.AnswerVerificationTest", "failedResearchCannotHideAsGeneralChat"),
    ("org.ecangi.agent.iaaa.deepmemory.BackupSecretValuesTest", "aRedactedResearchSnapshotDoesNotPreserveItsPositiveEvidenceBadge"),
    ("org.ecangi.agent.iaaa.deepmemory.MemoryBackupTest", "anImportedAnswerKeepsItsTextButDoesNotImportTheSourceBadgeOrOverrideLocalProof"),
    ("org.ecangi.agent.iaaa.SafePublicPageFetcherTest", "aPartialHttpPageNeverBecomesPublicSourceEvidence"),
    ("org.ecangi.agent.iaaa.cite.AnswerEnvelopeParserTest", "trailingDataFractionalMarkersAndConflictingAliasesAreRejected"),

})
UNIT_REQUIRED.update({
    ("org.ecangi.agent.iaaa.execution.TaskRunnerTest", "cancelAfterDispatchPreservesAnyUncertainEffectAfterReopen"),
    ("org.ecangi.agent.iaaa.execution.TaskRunnerTest", "cancellationBeforeClaimPreventsTheConsequentialExecutor"),
    ("org.ecangi.agent.iaaa.execution.TaskRunnerTest", "repeatedCancellationCannotEraseAnUnresolvedEffect"),
    ("org.ecangi.agent.iaaa.execution.TaskRunnerTest", "cancellationWithADamagedDispatchLedgerDoesNotAssumeNoEffect"),
    ("org.ecangi.agent.iaaa.ReturnedToolResultTest", "missingMalformedAndIncompleteReceiptsAreNotReportedAsSuccessful"),
    ("org.ecangi.agent.iaaa.ReturnedToolResultTest", "recognizedReceiptsDoNotNeedAGenericOkFlagForSuccessfulReads"),
    ("org.ecangi.agent.iaaa.IAAACoreTest", "anUnrecognizedArithmeticReceiptDoesNotSatisfyTheRequiredTool"),
    ("org.ecangi.agent.iaaa.ModelTransportRetryTest", "cancelledProviderCannotHandALateReplyToTheEngine"),
    ("org.ecangi.agent.cleanv2.SessionToolApprovalTest", "routedDenialCannotCreateARealFileWhileExactApprovalCan"),
    ("org.ecangi.agent.iaaa.cite.EvidenceScopeTest", "explicitWebRequestStillOffersAndExecutesTheExistingSearchTool"),
    ("org.ecangi.agent.iaaa.research.DeepResearchEngineTest", "failedSearchDoesNotAuthorizeAReadFromItsReturnedRows"),
})
ANDROID_REQUIRED = {
    ("org.ecangi.agent.e2e." + cls, method)
    for cls, methods in {
        "RemediationStartupStopTest": ("actualLauncherShowsAChatControl", "stoppedChatCannotPrepareAnAttachment"),
        "AlarmAuthorizationAcceptanceTest": ("aBareYesOrSameRequestCannotDispatchASecondAlarm", "onlyTheAuthorizedClockIntentLeavesTheNativeTool"),
        "LiveWorkspaceAcceptanceTest": (
            "existingFileIsNotOverwrittenOrReportedAsSuccess", "refusingTheApprovalDoesNotCreateAFileOrShowVerified",
            "pendingApprovalDismissesTheQuestionLadderBeforeAnySecondWrite", "newApprovalClosesReadOnlyDetailsBeforeAnySecondWrite",
            "indexedSourceLabelNeverDisplaysItsSyntheticStatusOrPrivatePayload", "realSavedBytesAppearAsVerifiedOnlyAfterExplicitApproval",
        ),
    }.items()
    for method in methods
}
ANDROID_REQUIRED.add(("org.ecangi.agent.iaaa.photos.PhotoDestinationAndroidTest",
                      "exactMediaUriReflectsARealMovedFileAndNoOpDoesNotCountAsMove"))

STATES = {"failure": "failures", "error": "errors", "skipped": "skipped"}


ANDROID_REQUIRED.update({
    ("org.ecangi.agent.e2e.DeepMemoryFailedWriteTest", "failedEditKeepsDraftOpenAndStoredTruthUnchanged"),
    ("org.ecangi.agent.e2e.DeepMemoryFailedWriteTest", "sameEditSucceedsOnceKeyIsBack"),
})

ANDROID_REQUIRED.add(("org.ecangi.agent.iaaa.execution.TaskDispatchAndroidTest",
                      "sealedDispatchFenceSurvivesReplacingOnlyTheTaskSnapshot"))

ANDROID_REQUIRED.update({
    ("org.ecangi.agent.e2e.EagleVisualHomeAcceptanceTest", "opensOnNavyWorkspaceWithRealVoiceAndPhotoEntryPoints"),
    ("org.ecangi.agent.e2e.EagleVisualHomeAcceptanceTest", "narrowWorkspaceKeepsTheAvatarClearOfTheMicrophone"),
    ("org.ecangi.agent.e2e.EagleVisualHomeAcceptanceTest", "composerActionsAndSafetyNoticeFollowTheScreenLocale"),
    ("org.ecangi.agent.e2e.EagleVisualHomeAcceptanceTest", "referenceDockShowsTheFiveNativeControlsAndFocussesTheComposer"),
    ("org.ecangi.agent.e2e.EagleVisualHomeAcceptanceTest", "approvalBlocksNewDockActionsButKeepsMuteAndVoiceStopAvailable"),
    ("org.ecangi.agent.e2e.PersistentTaskVisibilityAcceptanceTest", "durableTaskCompletionAndActualToolResultAppearWithoutNotification"),
    ("org.ecangi.agent.e2e.PersistentTaskVisibilityAcceptanceTest", "completedButUnverifiedWorkNeverFillsTheHomeProgressBar"),
})

ANDROID_REQUIRED.add(("org.ecangi.agent.e2e.ApprovalTraceAcceptanceTest",
                      "nativeApprovalWaitIsVisibleAndDenialHasNoWrite"))
ANDROID_REQUIRED.add(("org.ecangi.agent.e2e.ApprovalTraceAcceptanceTest",
                      "saveApprovalRemainsPendingWhileStoppedAndIsVisibleOnReturn"))

ANDROID_REQUIRED.update({
    ("org.ecangi.agent.e2e.VoiceOutputMuteAcceptanceTest", "muteIsSharedBySpeechOwnersAndSurvivesActivityRecreationWithoutReplaying"),
    ("org.ecangi.agent.e2e.VoiceOutputMuteAcceptanceTest", "realApprovalDialogOffersMuteWithoutApprovingDismissingOrWriting"),
})

ANDROID_REQUIRED.add(("org.ecangi.agent.e2e.RichAnswerBadgeAcceptanceTest",
                      "returnedTextCannotForgeAnEvidenceBadgeButTheVerifierCanFlagUnverifiedText"))

ANDROID_REQUIRED.update({
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "researchAnswerShowsCitationAndLabelsOnlyUnsupportedNumber"),
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "richAnswerDrawsTableBoldAndFlagsEachStatement"),
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "temporaryDraftCannotCreateADurableBackgroundTask"),
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "unsentDraftSurvivesRecreationWithoutMakingPrivateChatDurable"),
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "failedDeepResearchDoesNotSilentlySendOrSaveARegularAnswer"),
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "unattendedTurnDoesNotSendForegroundHistoryOrOfferPrivateTools"),
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "memoryDeletionRejectsStalePreviewAndFreshReviewMovesExactRecords"),
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "attachmentTextReachesOnlyTheApprovedPrimaryProviderBoundary"),
    ("org.ecangi.agent.e2e.ApprovalTraceAcceptanceTest", "recreatingWithApprovalPendingClosesItWithoutDispatchingTheWrite"),
    ("org.ecangi.agent.e2e.ChatEndToEndTest", "stopDuringPendingModelRequestNeverShowsLaterAnswer"),
    ("org.ecangi.agent.e2e.ChatTrashAcceptanceTest", "historyRenameIsVerifiedAndCannotOverwriteAKeyUnavailableStore"),
})
def read_result(root):
    cases, issues = {}, []
    for path in sorted(root.rglob("TEST-*.xml")):
        xml = ET.parse(path).getroot()
        suites = [xml] if xml.tag == "testsuite" else xml.findall("testsuite") if xml.tag == "testsuites" else []
        if not suites:
            issues.append(f"{path.name}: no JUnit suite")
        for suite in suites:
            counts = Counter()
            for t in suite.findall("testcase"):
                key = t.get("classname", ""), t.get("name", "")
                if not all(key) or key in cases:
                    issues.append(f"missing or duplicate test identity: {key!r}")
                counts["tests"] += 1
                marks = [STATES[e.tag] for e in t if e.tag in STATES]
                if len(marks) > 1:
                    issues.append(f"multiple outcomes: {key!r}")
                outcome = marks[0] if marks else "passed"
                cases[key] = outcome
                counts[outcome] += 1
            for field in ("tests", "failures", "errors", "skipped"):
                if suite.get(field) is None or int(suite.get(field)) != counts[field]:
                    issues.append(f"{path.name}: inconsistent or missing JUnit {field} count")
    if not cases:
        issues.append("no JUnit test cases found")
    return cases, issues


def assess(root, required, allowed_skips=()):
    cases, issues = read_result(root)
    for key in sorted(required):
        if cases.get(key) != "passed":
            issues.append(f"required test did not pass: {'.'.join(key)}")
    for key, outcome in sorted(cases.items()):
        if outcome != "passed" and not (outcome == "skipped" and key in allowed_skips):
            issues.append(f"{outcome}: {'.'.join(key)}")
    return Counter(cases.values()), issues


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("unit", "android"))
    parser.add_argument("reports", type=Path)
    args = parser.parse_args()
    if args.mode == "unit":
        passed, issues = assess(args.reports, UNIT_REQUIRED, {EXAM})
    else:
        passed, issues = assess(args.reports, ANDROID_REQUIRED)
    for issue in issues:
        print(issue, file=sys.stderr)
    print(f"JUnit {args.mode}: {passed['passed']} passed; {passed['skipped']} skipped; "
          f"{passed['failures']} failed; {passed['errors']} errors.")
    if args.mode == "unit" and passed["skipped"] and not issues:
        print("The one permitted live-provider exam remains NOT TESTED, not passed.")
    return int(bool(issues))


if __name__ == "__main__":
    sys.exit(main())
