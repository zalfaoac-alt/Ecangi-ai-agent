# Eagle CI quality floor — ORDER 19

This floor describes the approved S3 source and tests at
`fc9f8786558e992f42368983c20d414a69e7bd2c`. It is not an Android
acceptance decision, and a fresh candidate does not reset it.

- **Detekt 1.23.8:** the plugin's default rules, without a custom config,
  additional suppression or Detekt baseline. The normal Android-independent
  `:app:detekt` task produces the Checkstyle XML. Its aggregate threshold
  is not the gate: the CI check compares findings per rule, counting a
  previously unseen rule against zero only when the report itself is valid.
- **Kover 0.9.11:** `:app:koverXmlReportDebug` records the existing debug JVM
  test task. `:app` is the only Gradle module. There are no custom coverage
  exclusions. Compare exact covered/total line and branch counts as ratios.
- **CI:** Minimal Core publishes the original Detekt and Kover XML reports.
  Missing or invalid evidence fails, not zero. The existing JUnit, Lint,
  APK and separate Quality Gate checks are retained.

## Changing the floor

Do not update the baseline from CI or a candidate automatically. A revision
requires Claude's explicit engineering review and a separate committed
decision record with the reason, approved reference SHA and original evidence.
Then update the baseline and its pinned digest as reviewed. Treat any change
to the checker or CI configuration as part of that engineering review.

## Existing Android failures (not passing)

Reference: GitHub Actions run 49111025767, API 34 and API 35. The exact same
ten failures were recorded on S3 run 49319438969. No Android run belongs to
ORDER 19.

```
C4GovernanceDeviceTest.onlyTheOwnersExactPayloadIsSavedSilently
DocumentsAndroidTest.readsEagleAuthoredArabicPdfByItsLeafAndActualCreatedPath
EagleVisualHomeAcceptanceTest.opensOnNavyWorkspaceWithRealVoiceAndPhotoEntryPoints
LiveWorkspaceAcceptanceTest.existingFileIsNotOverwrittenOrReportedAsSuccess
LiveWorkspaceAcceptanceTest.indexedSourceLabelNeverDisplaysItsSyntheticStatusOrPrivatePayload
LiveWorkspaceAcceptanceTest.newApprovalClosesReadOnlyDetailsBeforeAnySecondWrite
LiveWorkspaceAcceptanceTest.pendingApprovalDismissesTheQuestionLadderBeforeAnySecondWrite
LiveWorkspaceAcceptanceTest.realSavedBytesAppearAsVerifiedOnlyAfterExplicitApproval
LiveWorkspaceAcceptanceTest.refusingTheApprovalDoesNotCreateAFileOrShowVerified
VoiceOutputMuteAcceptanceTest.muteIsSharedBySpeechOwnersAndSurvivesActivityRecreationWithoutReplaying
```
