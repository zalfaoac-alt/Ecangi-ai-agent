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

### ORDER 22 review boundary — OPEN, not an enforced approval yet

The expected baseline digest and checker digest now reside separately in
.github/quality/ratchet-pins.json. The checker verifies both digests.
This is integrity checking, not a substitute for independent authorization:
the pin and checker are still editable together until protected by GitHub.

The repository has no existing CODEOWNERS file, no rulesets were returned,
and the current branch is unprotected. Claude's authorized GitHub reviewer
login/team has not been established, and the connected app lacks branch
protection administration access (HTTP 403). Do not invent a reviewer.
Before accepting RAT-01, the owner/administrator must designate Claude's
actual GitHub reviewer identity with repository write access and protect
the destination branch with mandatory code-owner review, stale-review
dismissal and no unreviewed direct pushes or bypass. CODEOWNERS on that
destination branch must cover the following paths and itself:
.github/quality/ (including the baseline, pins, and decision records),
.github/scripts/quality_ratchet.py, .github/scripts/test_quality_ratchet.py,
.github/workflows/minimal-core-apk.yml, and .github/CODEOWNERS.
Require Claude's explicit review on the exact proposed commit and a separate
committed rationale for baseline changes. No automatic re-baselining.

### Measurement integrity

The checker additionally compares the evaluated Kover debug report task
configuration using an offline Gradle configuration-only dry run with the
same requested tasks. No new JVM or Android test execution is started by
the probe. It checks the actual filter collections, source scope,
instrumentation restrictions, extra reports, output, variant, module and
task graph. The existing textual guard remains as defense in depth.
Unreviewed build inputs (including new/applied scripts) are rejected by
their pinned full-file digests, a deliberately conservative review gate
for changes to executable build configuration; unrelated future build
changes may require engineering review even if metrics do not regress.
This tradeoff and the effective Gradle probe need Claude's acceptance.

Suppressions are compared by line, column, declaration anchors, brace
context, and full annotation arguments, not just a multiset of line text.
The lexical scope guard is intentionally conservative rather than a full
Kotlin/Java parser. Reports require checked Detekt file identities and
the :app Kover report title, package/class/source identities and consistent
LINE/BRANCH counters. Unchanged app sources require the exact reviewed
denominators. For changed sources, ratios and report consistency still
apply; no fixed denominator is invented for new code.

### RAT-05 original measurement provenance — OPEN

ratchet-baseline.json line 54 declares the original file as
app/build/reports/detekt/detekt.xml with SHA-256
668c023c18f64b2bee8e9b20e2c24fcc32394010966c28cdb79723a83a841442.
The existing ORDER 19 artifact 16807043220 contains that same path but
its actual bytes hash to
46149379ec822a8f5fcb9e72fccb8384d611e1bb8eeeb78c6c4ec80c435cb419.
All 37 per-rule counts and Kover ratios match. The original measurement
bytes producing the earlier digest have not been located; Dot must
provide them for independent verification. No recorded metric or digest
has been changed.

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
