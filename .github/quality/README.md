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

Do not update the baseline from CI or a candidate automatically. The expected
digest is in the separate reviewed file ratchet-baseline.sha256. Review the
baseline, digest, checker, and Gradle enforcement and workflow together.
Any baseline change also requires a separate committed engineering rationale
with the original measurement, reason, and original evidence.

Approval is recorded in .github/quality/claude-audit.json, **not** by a GitHub
approval or CODEOWNERS. Claude and the owner share the GitHub account. Separate
GitHub branch protection is an owner setting and is not represented here.

1. Create the exact candidate code commit. Give Claude its full SHA and diff.
2. After Claude explicitly approves that SHA, commit only claude-audit.json as
   its child, with decision APPROVED, reviewed_head_sha, date (YYYY-MM-DD), and
   evidence mapping RAT-01 through RAT-05 to file:line or file:start-end on the
   approved code commit. The audit-only commit cannot name its own SHA.
3. Missing approval, a different reviewed SHA, or any code change in the
   audit-only commit fails CI before the build. A new change needs its own
   review. This verifies record binding, not the account identity of an editor.

Both Kover counters must use the reviewed :app denominators. Changes to the
measured population need new engineering review. The Gradle init script
checks resolved variant/report and instrumentation inputs after project
configuration, including settings applied by other scripts.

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

### Evidence integrity hardening (AUDIT40 B21–B25)
The existing Detekt `:app:detekt` task's measured input universe is `app/src/main` and
`app/src/test` Kotlin sources. Clean files do not appear in the Checkstyle XML; the
Gradle init guard therefore records a complete actual SourceTask input receipt
(`app/build/reports/detekt/detekt-inputs.json`) with the checked-out SHA, each source
SHA-256, and the XML SHA-256. The reader requires exact membership, unchanged
tracked sources, and matching bytes. `androidTest` remains a separate instrumentation
source/evidence layer; this change does not reduce or expand Detekt's existing inputs.
Kover XML must reconcile root, package and class totals (and sourcefile totals where
provided), with unique identities; JUnit rejects unknown/nested case markup, and whole
class requirement references cannot be fulfilled by obsolete methods. No reviewed
baseline or pinned threshold is changed. An independent audit and actual official
reports are still required; an input receipt is not cryptographic attestation of an
untrusted builder.
