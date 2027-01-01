# EAGLE controlled remediation register • 2026-12-05

**Release decision: NO-GO.** Source baseline and recovery commit: `1cdca765d34f2f217ab7e097714136e1dc144b73` on `phase8/work`; remediation branch `phase8/remediation-dot`. No changes to `phase8/work`, stable, or installed signature in this batch. Implementation: GPT Dot. Independent review requested from the owner's Claude session; not yet performed.

Compared baseline against [91383b2](https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/91383b2...1cdca76) (three commits), [d8eb8c8](https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/d8eb8c8...1cdca76) (one), and the then-current `phase8/work` (identical). The changes after 91383b2 touch visual layout, tests, CI triggers and trial version identification; no approval, signing-key replacement or memory store fix is in that delta.

## Baseline evidence (do not count as candidate evidence)

- [Unit/APK workflow 47454610772](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47454610772), second attempt: XML artifact 15904508282, **1,214 pass / 0 failure / 1 excluded live DeepSeek test**. The required live behavior remains NOT_TESTED in this baseline.
- [Standard Android workflow 47454610918](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47454610918): Android 15 **37/37** verified from XML artifact 15904223252; initial Android 14 job failed at Maven HTTP 429 before tests; failed job retried separately.
- [Separate Trial workflow 47454610452](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47454610452): **36 pass / 1 fail** in XML artifact 15902879527. `ChatEndToEndTest.twoTruncatedResponsesShowResponseTruncated` failed at `ChatEndToEndTest.kt:38` finding a displayed Send button; line 171 checking the response was never reached. Cause open.
- Earlier `91383b2` standard Android 15 job **36/37**. The separate authorization test `LiveWorkspaceAcceptanceTest.refusingTheApprovalDoesNotCreateAFileOrShowVerified` timed out at `startSave:89` while waiting for the approval prompt, **before** clicking Deny. This does not establish an unauthorized write or a proven test-environment issue. It passed in the latest standard Android 15 XML; root cause remains open.
- Lint artifact 15904642150: two errors (API 29 boundary, state producer), 31 total issues. The APK workflow marks Lint continue-on-error at `.github/workflows/minimal-core-apk.yml:44`; a green overall run is not a Lint pass.

## Findings

Open means either not revalidated or not yet remediated. No row is fully closed. Scoped independent reports are cited separately; see the latest batch for scope and SHA.

| ID | Priority | Status | Baseline evidence or proof required |
|---|---|---|---|
| EAG-001 | P0 | CONFIRMED; NO-GO | `app/build.gradle.kts:29`: actual verified v2 APK certificate matched a PrivateKeyEntry present in the public source. Owner approval required before migration. |
| EAG-002 | P1 | PARTIAL; CI-tested explicit failures | `IAAACore.kt:292–293`: completion inferred from no exception except for one special-case tool; classify explicit typed results before success. |
| EAG-003 | P1 | OPEN | Classify and trace all actual call paths; include screen, local mutations, sensitive reads, outbound data. |
| EAG-004 | P1 | OPEN | Assess each screen-action freshness check at real dispatch time. |
| EAG-005 | P1 | OPEN | Trace private-data boundaries in model context, web calls, attachments and fallback. |
| EAG-006 | P2 | OPEN | Compare tool effects, operation receipts and independent read-back in UI and worker. |
| EAG-007 | P2 | TESTED on exact CI head | Required Lint succeeded with zero errors; 27 warnings remain. Requires independent review. |
| EAG-008 | P2 | OPEN | Measure real coverage and assert failure semantics; test count alone is not evidence. |
| EAG-009 | P1 | OPEN | Fault injection must retain usable prior backup. |
| EAG-010 | P1 | OPEN | Fault injection across stores, rollback/reconcile, no partial-success claims. |
| EAG-011 | P1 | INDEPENDENT SCOPED PASS; UI NOT_TESTED | See Batch 07: retain the committed in-session view on a failed save and show an explicit failure. |
| EAG-012 | P1 | TESTED locally (decode/import only) | See Batch 03. Review historical records already promoted and local v1 provenance separately. |
| EAG-013 | P1 | PARTIAL; old independent tests still fail; new explicit path needs review | See Batch 06; derived memory is separate. |
| EAG-014 | P1 | OPEN | Inventory actual stores and owner-approved backup scope; do not export task replay state. |
| EAG-015 | P1 | OPEN | Audit secret handling on ingestion, history, restoration, output and outbound paths. |
| EAG-016 | P1 | OPEN | Trace temporary chat artifacts across reset/stop and disk reload. |
| EAG-017 | P1 | OPEN | Entailment/contradiction benchmark with independent held-out evidence. |
| EAG-018 | P1 | OPEN | Non-numeric, temporal and source-authority evidence tests. |
| EAG-019 | P1 | OPEN | Goal acceptance must be derived from the original requested effect, not a valid-looking tool response. |
| EAG-020 | P1 | PARTIAL; CI-tested persistent pause/uncertain effect | Crash-window and resume fault tests; no repeat on uncertain external effects. |
| EAG-021 | P1 | OPEN | Prove stop propagates to actual active effects across all engines. |
| EAG-022 | P2 | PARTIAL; local record verification tests | End-to-end scheduling receipt, denial and persisted result formats. |
| EAG-023 | P1 | PARTIAL; exact alarm arguments tested; one-shot approval open | See Batch 04; the legacy alarm follow-up is not a linked approval. |
| EAG-024 | P1 | TESTED locally (foreground truncation only) | See Batch 02; consent is still open outside this gateway and for mutable targets. |

## EAG-001: signing migration acceptance conditions, not authorization to perform it

APK artifact 15904178492 from the baseline workflow, raw APK SHA-256 `7565d62c71501c24728fedcf9cd3cf843518645b1070ae0c946b11bfdd06b764`. Verified via `apksigner verify --verbose --print-certs`; APK signer certificate SHA-256 matches the certificate in the checked-in signing entry. Do not treat deletion of that entry as making previously distributed signatures trustworthy. No private key material copied to this register.

Recommended default: new package identity with an offline private signer **only after** a validated encrypted export and import on a clean Android profile; leave the existing installation and its data intact during rehearsal. Inventory storage and Keystore-bound secrets; do not assume they transfer across identities, and do not export live task or approval state for automatic replay. Verify data totals and identity locally, document which settings must be reentered, and obtain owner approval before signing migration, install-over-existing, or promotion. Only consider an in-place lineage-based alternative after reviewing its trust implications and device compatibility separately. [Android app signing guidance](https://developer.android.com/studio/publish/app-signing).

For each change, record original and implementation SHA through this file's immutable commit link, files and lines, fault scenario, observed results, remaining risk and separately sourced auditor verdict. Done requires independent verification plus the owner's device test where applicable.


## Batch 01: persistence receipts, EAG-011

- Scope: hold a tentative explicit-memory entry out of the read cache until the encrypted store accepts the write; propagate a failed store write when the owner confirms a disputed fact. Does not replace the backup protocol or complete EAG-009/010/013.
- Added `SovereignMemoryTest.failedRememberIsNotReadOrPersistedOnTheNextWrite` and `FactStoreTest.confirmingCorrectionCannotSucceedWhenDeviceKeyIsUnavailable`. Injected a temporarily unavailable device key after seeding actual encrypted fixture data; assert original file bytes stay intact, live reads exclude a failed entry, and a later successful write does not resurrect it. For confirmation, check refusal and reopen the encrypted store.
- Same test source and isolated compiler inputs: baseline **24 pass / 2 fail** on those exact new regressions; changed code **26/26 pass**. This is a targeted JVM run, not the full Gradle matrix and not an Android device or independent acceptance. Fixture logs use no user data.
- Re-run the two suites on the batch commit using `gradle :app:testDebugUnitTest --tests '*SovereignMemoryTest' --tests '*FactStoreTest'`. CLI all-tests, Android key lifecycle, UI feedback on failure, and independent holdout are still NOT_TESTED for this commit. Do not close the finding until independently reviewed.


## Batch 02: foreground approval preview completeness, EAG-024 (partial)

- Original: Batch 01 at `8eaff2ee4810c8f91c4e53bc64d0860c46b4adda`. The preceding `SessionToolApproval.kt:35–44,58–76` clipped content but granted approval for the original arguments. `DocumentsModule.kt:75–81` also clipped before returning its own preview.
- The real foreground approval gate refuses oversized previews/targets rather than letting the approval cover text it cannot show. The document module returns its full preview to that gate. Existing cancellation, exact argument binding, and per-card randomness remain; no other authorization is granted. Very long writes now require a smaller request or a future full-preview mechanism.
- `SessionToolApprovalTest`: present baseline **10 pass / 3 fail**, patched **13/13** in identical isolated JVM harness against production session-gate source (outside full Gradle). The new cases deny clipped writes, deny incomplete affected-memory listings, deny oversized custom-module preview, and preserve approval at the exact visible boundary. `DocumentsModuleTest.documentModuleDoesNotAuthorizeContentBeyondWhatTheDialogCanShow` is added for full Gradle CI and remains NOT_TESTED here.
- Remaining risk: voice and persisted tasks have separate authorization paths; no claim of unification, safeguarded live mutation of affected entries, exact capture on Android, or independent approval by Claude. EAG-024 remains open to further verification and remediation.

## Verified CI receipts for Batches 01 and 02

- Batch 01 `8eaff2ee4810c8f91c4e53bc64d0860c46b4adda`: quality run 47457523703, unit/build 47457523681 (attempt 2). JUnit ZIP artifact 15906806031: 1,216 passed, no failures, one skipped live provider exam. Both named EAG-011 tests passed.
- Batch 02 `59c5263d7aff599c667d216350d5a4c5016d3675`: quality run 47459849135, unit/build 47459849169. JUnit ZIP artifact 15905553959: 1,221 passed, no failures, one skipped live provider exam. The named `DocumentsModuleTest` case and foreground-gate regressions passed.
- Both JUnit ZIP archive hashes matched GitHub's recorded digests. Neither run proves Android behavior or independent acceptance. Compilation is not a release clearance, and EAG-001 remains a signing blocker.

## Batch 03: fail-closed fact status decoding, EAG-012 (partial)

- Original `59c5263d7aff599c667d216350d5a4c5016d3675`, `FactStore.kt:182–190`: the decoder converted unrecognized and missing status to CONFIRMED regardless of provenance. A versioned row or a backup with no valid status could be promoted just by reading it.
- Decode unknown or malformed values, explicit null, and missing status in a versioned store or a backup as PROVISIONAL. Honor explicit valid states. The tested compatibility exception is a genuinely absent field in an existing local v1 array only; it is not applied to backup/import or to an invalid explicit field. Relevant code: `FactStore.kt:145–152,185–201`.
- Same production Kotlin/JUnit harness, identical added tests from `FactStoreTest.kt:135–166`: `unknownExplicitStatusesNeverBecomeConfirmedWhenLoading`, `versionedFactWithoutStatusIsNotConfirmed`, `restoringFactsDoesNotInferConfirmationFromAnUnknownStatus`. Before: 26 passed, 3 failed. After: 29/29 passed, including the unchanged legacy compatibility test and a reopen after import.
- Not tested here: exact-head full CI, Android end-to-end use, independent cases. Does not retroactively reclassify rows already written explicitly CONFIRMED, authenticate status values in backups, resolve merge conflicts for an existing confirmed ID, or establish legacy v1 provenance beyond the existing compatibility contract. Do not close EAG-012 or change per-user data from this batch.


## Batch 04: reject authority inherited from unrelated conversation turns, EAG-023 (partial)

- Original `efafd53e7e9303f00ef150c49e0fbb5f8ce7cd34`: `PhoneIntents.kt:165–176` counted almost any utterance of at most six words as a follow-up for every mapped phone tool. `ActionGate.kt:66–72` uses that decision for reversible actions, opening external communication, and non-read-only screen control.
- `PhoneIntents.kt:152–181` now requires a matching request in the current turn for every tool in this gate, except the pre-existing alarm follow-up under its narrower grammar. That exception requires an earlier direct matching order and an exact acknowledgment or valid isolated time correction. Existing tests for an explicit current action and the existing alarm follow-up are unchanged. Earlier turns may still provide context, but are not authority for the other tools here.
- Same added tests `PhoneIntentsTest.priorTurnDoesNotAuthorizeCurrentPrivateOrExternalActions`, `PhoneIntentsTest.unrelatedShortTextIsNotAnAlarmFollowUp`, and `ActionGateTest.aNewTurnCannotReuseAnEarlierSensitiveRequest`: baseline 18 passed/3 failed, fixed 21/21 in an isolated JVM run. Compiles actual production authorization, command and screen policy logic with Android SDK types; only the unrelated EnableService cancel hook is stubbed and is not used. No phone actions were performed.
- Full CI, Android, and independent cases remain outstanding. The legacy alarm path still lacks evidence that the acknowledgment refers to the matching earlier alarm; it is not consent bound to exact arguments. This batch does not solve all ambiguity in same-turn natural-language recognition or cover authorizers outside PhoneIntents/ActionGate. Do not close EAG-023.
- EAG-012 CI note: the first attempt of 47463120941 ended in project configuration with Maven HTTP 429 before running tests; only its failed job was retried. Do not count the first attempt as a pass or test failure.


## Verified CI receipts for Batches 03 and 04

- Batch 03 `efafd53e7e9303f00ef150c49e0fbb5f8ce7cd34`: build/unit 47463120941 attempt 2, quality 47463120953. JUnit artifact 15909308734: 1,224 passed, zero failures/errors, one skipped live provider exam. All three EAG-012 cases passed.
- Batch 04 `a9617528c11701b723f163c99600e3b46445e2fb`: build/unit 47466050043, quality 47466050334. JUnit artifact 15909633531: 1,227 passed, zero failures/errors, one skipped live provider exam. All three EAG-023 cases passed; the EAG-012 cases still passed.
- Both JUnit archive digests compared to GitHub and matched. Neither proof includes Android instrumentation or independent audit.

## Batch 05: make Android Lint an actual artifact gate, EAG-007

- Exact parent `a9617528c11701b723f163c99600e3b46445e2fb`, Lint report 15909663381 (GitHub digest matched): 2 errors, 27 warnings, 2 informational findings despite a successful build. The errors are `NewApi` at `PhotoPreviewLoader.kt:54` and `ProduceStateDoesNotAssignValue` at `ApprovedAvatarPortrait.kt:49`. No findings suppressed.
- `PhotoPreviewLoader.kt` declares API 29 on the private helper that directly calls the API 29 method. The only caller checks the runtime SDK before entering it; existing URI, timeout, cancellation, and failure behavior remain unchanged.
- `ApprovedAvatarPortrait.kt` now uses remembered bitmap state with a coroutine keyed to the same context, with loading still off the UI thread and state published on return. Only the original approved asset identifiers are used; no asset or permissions changed.
- `.github/workflows/minimal-core-apk.yml` runs Lint without the continue-on-error override, before assemble/upload; Lint and JUnit evidence are still uploaded with always(). Static workflow checks verified both old bypasses and the new gate order; this alone is not dynamic success. The local offline lint attempt was blocked before configuration by the missing AGP 8.7.3 marker. Require exact-head lint XML and job status before closing EAG-007. No test deleted or weakened; there is no Android phone or independent acceptance from this batch.


## Exact CI receipt for Batch 05

- At `c8a3cd54bdc24f0bfcca4d72fabce593e60acf72`, quality 47468977018 and build/unit 47468977100 passed. The job records Android Lint (required) succeeding before APK assembly/upload.
- Lint archive 15910781983 matches GitHub's digest: **0 errors**, 27 warnings and 2 informational findings (two previous error IDs gone, no suppressions added). JUnit archive 15911325453 also matches: **1,227 pass**, zero failures/errors, one excluded live provider exam. This is not an authorization to distribute the debug APK.

## Batch 06: keep trash out of conversation recall, EAG-013 (partial)

- Original `c8a3cd54bdc24f0bfcca4d72fabce593e60acf72`: `DeepMemory.kt:133–145` ranked all sessions regardless of their trash flag; `VoiceCommandLog.kt:17–27` fed a recent trashed voice exchange back into context and automatically untrashed it on a new command; `ChatHistoryManager.kt:131–136` allowed a stale screen snapshot with a newer message timestamp to overwrite the stored trash/restore decision.
- Filter trashed conversations before indexing; reloading persisted data retains the decision. New voice sessions use a separate ID when all previous voice sessions are trashed, without changing the discarded records. Ordinary foreground saves keep the on-disk trash flag; the newer message snapshot is still retained. Explicit trash/restore still uses the locked history update.
- Same new tests, older code vs corrected code: 10 passed/3 failed then 13/13 passed in targeted JVM runs. `ConversationTrashTest.rebuildAfterReloadDoesNotRecallTrashedMessagesUntilExplicitRestore`, `VoiceCommandLogTest.newVoiceCommandsNeverResumeAnArchivedConversation`, and `ChatHistoryManagerTest.screenSnapshotsCannotChangeTheStoredTrashDecision`. This compiles the actual selection/serialization/merge/voice logic, not an Android UI or encrypted restart test.
- Remaining: prove live Android workflow with storage and an independent review; trace summaries, facts derived before deletion, backups, and concurrent requests that already copied context. No retroactive purge or restoration of user data performed. Do not close EAG-013.


## Exact CI receipt for Batch 06

- `033b4a1f21d3fc34cef847b0a1bd082c9db2dea4`: build/test 47471983928; quality 47471983985. Verified GitHub archive digests for JUnit 15912222048 (1,230 passed, zero failures/errors, one live provider exam excluded) and Lint 15912436354 (zero errors, 27 warnings, two information findings). All three EAG-013 regression cases passed. No phone/independent acceptance.

## Batch 07: EAG-011 follow-up after independent audit

- Owner forwarded the rejection of `8eaff2e`; the auditor's unchanged `AuditEag011Test.kt` is sourced from branch `audit/eag-011-claude`, commit `0d8761724c58e2ef9d3fad9e6fbfea174908b5f6`, test blob `221c058857112a74e11eddca5477ffbe93ec37d0`.
- Reproduced on the exact prior correction branch source `033b4a1f21d3fc34cef847b0a1bd082c9db2dea4`: `confirm` returned false as intended, but the auditor assertion showed `session=[]`, expected the committed value, got null. `FactStore.kt:167–170` invalidated the cache on failure and the next read still lacked the key. Separately, an actual blocked staging path produced an uncaught IOException; that path did not clear the mutated facts.
- In `FactStore.kt` each mutation stages changes separately from the committed snapshot; save success is the only publication point. A new slot is now published as one write. A failed first read still prevents writes. A missing key, expected I/O failure or access failure aborts the change without evicting the last valid in-session snapshot. In `DeepMemoryScreen.kt` fact actions check the result, preserve drafts on failure, and display an explicit not-saved message. UI behavior is not dynamically tested here.
- Tests: unchanged `AuditEag011Test.aFailedConfirmationLeavesTheSessionViewUnchanged`, `FactStoreTest.confirmingCorrectionCannotSucceedWhenDeviceKeyIsUnavailable`, `SovereignMemoryTest.failedRememberIsNotReadOrPersistedOnTheNextWrite`, plus `FactStoreTest.aWriteFailurePreservesTheCommittedViewAndCannotLeakIntoTheNextSave`. Same isolated JUnit harness before and after: 29 passed/2 failed before; 31/31 passed after. The latter new test also checks byte-for-byte primary-file preservation and reopen after a later successful save.
- Exact full CI, Android screen behavior and the auditor's new verdict remain necessary. EAG-011 is not closed by the implementer. No merge, release, or signing changes.


## Batch 08: Execution Integrity, EAG-002 first repair

- Starting SHA `17b2e38d7c5d1ccfbfa60e9de39e86a17e01bf47`. `IAAACore.kt:295–296` turned any native return into success except for the special screen-tap receipt. Examples are the existing structured failures from `ReadDocumentNativeTool`, `ScreenPolicy.error`, network receipts, and document save receipts.
- `ReturnedToolResult.kt`: classify recognized top-level failures without guessing from prose or nested data. Keep the original result and a separate transport flag for receipts/diagnostics. An explicit failure no longer satisfies the required-tool gate or goes to the model as success. Normal return without explicit failure is still not independent verification of the requested effect.
- `ActionPolicy.kt:25–31`: a returned failed payload still marks formerly recognized private/untrusted tools as such, but URLs in failed payloads cannot become trusted. A never-returned payload (e.g. an exception or a pre-dispatch refusal) does not introduce these effects. The journal still receives the transport status so it can inspect the native error/receipt rather than losing the distinction.
- Isolated JVM: 8 passed/2 failed before, 10/10 after. `ReturnedToolResultTest` covers explicit failure, non-error nested data and tap compatibility, and privacy bookkeeping. `IAAACoreTest.aStructuredFailureCannotSatisfyTheRequiredToolOrReportSuccessToTheModel` is added for full CI and not run in the isolated harness. No tests weakened.
- EAG-002 scoped path only. Legacy receipt schemas and other engines still need review. EAG-006/019 goal verification, EAG-020 replay across crash/resume, and EAG-022 scheduling receipts are not closed by this change. No Android, independent or release acceptance.


## Batch 09: respond to independent audit of 033b4a1

- Parent `0d2108aa7f8b9536ea81674ce0f5bb5ad24a9d13`. The owner's auditor test from `audit/remediation-claude@b7afc94af37b7fe18806b140765edcfd5c8df87d` was imported byte-for-byte (blob `19e8dd597e184510c983296cabeee57250140c9d`). No edits to the auditor branch or assertions. The audit on `033b4a1` remains valid for that commit.
- EAG-011: the later transactional store and explicit screen failure present at `17b2e38d7c5d1ccfbfa60e9de39e86a17e01bf47` are unchanged. Its dedicated run stopped before tests (Maven HTTP 429). Descendant run 47500432583, exact SHA `0d2108a`, verified JUnit archive 15924667331: 1,236 passed, zero failures/errors, one live provider exam excluded. The named EAG-011 auditor and writer tests, EAG-024 document preview test, EAG-013 tests and EAG-002 full integration test passed. This is not a new independent verdict and did not exercise Android UI.
- EAG-023: support anchored Arabic and English time-only alarm corrections following a direct alarm request; accept Arabic digits in the owner's phrase. Only the named alarm tool qualifies. Before Android intent dispatch the tool checks the exact requested numeric time and rejects an added label in this path. The clock app's behavior (creation versus editing an existing alarm) is not proven. Legacy bare affirmative behavior is unchanged and remains a separate open issue.
- Same auditor suite before this change: 34 passed/1 failed, precisely `eag023_arabicAlarmCorrectionStillWorks`; after: 35/35 including both EAG-012 cases and EAG-011. Phone and action gate suite 22/22 with actual Android intent bridge compiled against SDK types; no intent sent. EAG-024 isolated foreground tests 13/13; EAG-013 isolated storage/recall/voice tests 13/13. Neither closes the independent UI/device or missing pathways.
- EAG-002 follow-up: separate quality workflow 47500432596 rejected `IAAACore.kt` at 303 lines despite tests passing. Relocated the unchanged record type beside its classifier; core now 299 lines. No quality rule bypassed. Isolated execution-result tests still 10/10. Exact new CI pending.
- EAG-007 warning triage using verified Lint XML 15912436354: 27 warnings; priority review includes 3 TLS trust-manager warnings in a Bouncy Castle library (runtime reachability not established), 1 Android pre-12 backup rules warning, and 1 Android 14 selected-photo-access warning. The remaining 22 are dependency/target versions (5), plurals (4), API constants (3), shared preferences (2), EXIF (2), icons (2), accessibility (2), test visibility (1), and SDK resource redundancy (1). No warnings suppressed or declared resolved. No merge, release or signing changes.

## Exact CI receipt for Batch 09

- At `4e9602ce76c4e90e2bc122094220e9d272840ef7`, quality 47501148857 and build/unit 47501148876 passed. Verified GitHub archive digests for JUnit 15924444572 (1,241 passed, 0 failures/errors, 1 skipped live provider exam) and Lint 15924373254 (0 errors, 27 warnings, 2 infos). All four tests in the unchanged `AuditRemediationTest` passed. This run is not a fresh independent verdict or an Android phone test.

## Batch 10: pause cannot trigger replay of an unsettled operation, EAG-020 (partial)

- Parent `4e9602ce76c4e90e2bc122094220e9d272840ef7`. The long-task UI pauses via `ExecutionStore.apply(PAUSE)`. Previously the store could preserve RUNNING step/lease under PAUSED, then return to QUEUED by Resume and rerun a side effect without knowing the first outcome.
- Under the existing durable store lock, pause of a running consequential step (and resume of a legacy paused, unsettled consequential step) instead transitions to OUTCOME_UNKNOWN, releases the lease and revokes the affected approval. The late worker's original lease cannot overwrite this decision. Resume alone cannot run the operation; explicit owner outcome resolution and new approval are required before retry. A paused read or an idle queued task keeps its existing path.
- Unchanged baseline test workload with the same two added fault cases: 33 passed/2 failed before, 35/35 after. `TaskRunnerTest.pausingAnInFlightEffectSurvivesReloadWithoutReplay` holds a synthetic call, applies Pause and checks a late return, reload and attempted resend. `TaskRunnerTest.aLegacyPauseWithAnUnsettledOperationCannotResumeDirectly` checks a persisted legacy fixture, including revoking the plan approval. No real calls were made.
- Scope: not proof that an already dispatched effect stopped, not coverage of restoration from arbitrary older QUEUED snapshots, no WorkManager or handset integration proof. Continue EAG-020 before closure. No merge, release or signing changes.

## Batch 11: commit chat trash and restore separately from message saves (EAG-013)

- Parent `d7105ebd5f5fdb3d51b84b030fac662c43cdf6e9`. Reproduced both original, unmodified `AuditEag013Test` failures from `audit/remediation-claude-head@a0a5f0466641ef21a4f10c69252b23073922f3a0`, blob `0baa420efeec83ca0a6a153e11cff27a497158c4`. These cases pass only two anonymous snapshots to ordinary merge. They cannot distinguish a user's new decision from a stale flag; they still fail and are not presented as passing. The fix gives the UI a separate, explicit operation. Ask the auditor to re-run the actual action followed by an ordinary save and reload, not to modify the old assertions.
- Before: `HistoryDialog.kt:41–45,73` already attempted a locked write on each click, but swallowed failure and immediately displayed the unconfirmed result. Ordinary merge intentionally kept the stored decision; changing that would reintroduce stale-screen resurrection. Also `CleanChatScreen.kt:56–61` picked the most recent record on restart even if it was in the trash.
- Now: `ChatHistoryManager.setTrashed` records a per-session monotonic revision independent of message timestamps, checks the decision against the revision displayed, writes under the existing lock and checks the read-back. The UI changes only when it can confirm persistence; otherwise it displays a failure. Ordinary message saves preserve both stored trash flag and revision. Startup selects only active sessions, and a successfully trashed current idle chat is detached. The dialog blocks trash for the current chat while it has a live request.
- JVM suites: `ChatHistoryManagerTest.explicitTrashAndRestoreSurviveEncryptedReloadAndStaleMessageSaves` verifies real sealed fixture files, reload after both decisions, older-screen messages retained, stale decision rejection and startup selection. `anUnwrittenOrUnreadableTrashDecisionDoesNotGetReportedAsSaved` checks failed or unverifiable commits. Other previous tests unchanged.
- Added `ChatTrashAcceptanceTest.anExplicitTrashDecisionSurvivesAtomicFileReloadAndAStaleSave` for Android using an isolated directory, no owner data. Not run here; no phone or CI proof for this commit yet. Derived facts and summaries, outputs already handed to an in-flight request, and separately authorized restores of whole backups are outside the scoped correction. Do not mark EAG-013 closed without independent re-review. No merge, APK delivery or signing changes.

## Batch 12: bind the alarm dispatch to the owner's requested arguments (EAG-023)

- Parent `b6955c318fc122808e9d41efa5e61ff0fd0e14ea`. The independent audit on `4e9602ce` (run 47502736960) found that the guard only compared arguments for time corrections. It bypassed comparison for both a direct command and the legacy short affirmative.
- The native tool checks the exact numeric time and explicitly quoted label for direct commands and an eligible follow-up. A bare affirmative inherits only the immediately preceding owner order's parsed arguments, and a time-only correction preserves its explicitly authorized label. Unrecognized/compound orders, unrequested labels, extra conditions, and non-matching times are denied before sending an Android intent. The tool no longer suggests that the clock always asks for confirmation; it may save immediately.
- Focused JVM suite, same test sources: 22 passed and 4 failed on parent, 26/26 on the patch, 0 skipped. The added cases exercise direct and affirmative paths, Arabic/English/French numeric times, quoted labels, and rejection of unsupported scope. The Android instrumentation case `AlarmAuthorizationAcceptanceTest.onlyTheAuthorizedClockIntentLeavesTheNativeTool` uses the actual native tool and records intents without launching Clock; not run here.
- This is a strict grammar, not general language understanding. Unrecognized forms must be restated; no dates or recurring behavior are inferred. This patch does not introduce pending one-shot approval for the legacy affirmative, confirm an alarm record in a Clock app, or change timers and other intents. Independent audit, Android execution evidence and release remain open.

## Batch 13: prove local schedule changes without claiming delivery (EAG-022)

- Parent `d4d392390f9df344534cdfaa1e10c37c234a8da6`. `ScheduleTools.kt` previously emitted three incompatible identifier-only formats, while `StepVerifier.kt` trusted some non-read-back identifier/status combinations. A recurring entry could be written before its selected days in a separate update.
- `ScheduleStore.add` now saves time, text and weekdays in one sealed replacement. `ScheduleStore.confirmAndRegister` checks the entire exact row from the current file under its lock (never the recovery copy) before calling the existing Android scheduler. The tool refuses invalid weekday selectors, including mixes of known and unknown codes, rather than broadening the schedule.
- `ScheduleReceipt` returns a versioned receipt for the same operation, with read-back time, weekdays and instruction digest for creation, and a read-back disabled target ID for cancellation. `TaskRunner` supplies the immutable original arguments to the verifier. No configuration, displayed output, callback return or local read-back proves Android execution or notification delivery. [Android AlarmManager documentation](https://developer.android.com/develop/background-work/services/alarms).
- Scope: this does not close EAG-022. Independent Android testing must cover permission/exact-alarm fallback, midnight/timezone changes, reboot/Doze, and late periodic work after cancellation. Registration errors after the write are not safe evidence that nothing happened. No real alarms/notifications were issued for these tests.
- Prior EAG-023 head: quality run 47503813218 passed; unit/build run 47503813212 attempt 1 stopped before tests when Maven returned HTTP 429, not a confirmed code failure. Locally the 6 unmodified tests from auditor tree `743a05f` (blob `bedf161b51b01a58b4183891e2a39dfdd2d09f5f`) and 26 focused phone/gate tests passed on `d4d3923` (32/32 versus 25 pass, 7 fail on parent). No approval or installation of APK.
- Latest audit reconciliation: EAG-011 code and memory-store failure cases independently pass in reported scope on `4e9602ce`, real UI not tested (audit 47502736960). EAG-013 old merge-only tests remain failing; use the explicit trash/restore entry point on `b6955c3` and independently verify encrypted reload and real UI. EAG-002 code is not merely CONFIRMED (see Batch 08); EAG-020 is not untouched (see Batch 10). Neither is closed. EAG-020 quality 47502212612 and build/units 47502212597 passed; EAG-013 quality 47502534038 and build/units 47502534026 passed. These workflows did not prove Android UI.
- Local evidence: 63/63 JVM tests incl. scheduling, task runner and answer reconciliation; zero skipped. The same legacy-ID regression failed on the unchanged parent (57 pass, 1 fail across the shared tests). Five new receipt-specific tests also passed (exact time/text/days, wrong or disabled target, partial weekday selector, stale and corrupted primary file). Tests exercised actual Kotlin store/read-back and verifier; the Android worker was not used. Local full Gradle stopped at offline project setup (AGP 8.7.3 unavailable), before any tests.

## Batch 14: explain a blocked oversized approval (EAG-024)

- Parent `32d78a22fa107a09f9701b33a2998c42a5449995`. Earlier approval gate refused previews whose full operation could not be shown, but the generic denial hid the reason. The protected operation is still not run and no clipped preview is ever held for consent.
- `SessionToolApproval.refusalCode` reports a distinct bounded reason; `NativeToolOrchestrator` forwards it without dispatch; the workspace shows a blocked operation and ActionHonesty shows the reason in Arabic, English or French without exposing the payload or internal code.
- Targeted JVM: 14/14 foreground authorization tests plus 64/64 execution/scheduling/display tests, zero skips. Both approval denial and its message are covered. The new scripted `IAAACoreTest.anOversizedDocumentApprovalIsRefusedBeforeNativeDispatchWithAnExplicitReason` is for exact-head CI and was not part of the separated JVM harness; Android UI also not exercised.
- This is not full large-document approval or consolidation across live voice and persisted task approval. The safe cap remains; the owner may request shorter content or a smaller scope. Large previews and remember's separate direct path are open. No authorized replacement of approved UI or release.

## Batch 15: distinguish a written document from the requested artifact (EAG-006/019)

- Parent `d2948a3a8b999bfc796be70af44026b905000e5c`. Before, TaskRunner accepted any save receipt containing a byte count and a read-back flag, even for a different file, and counted a PDF with pages as content-verified.
- `SaveToFileNativeTool` emits SHA-256 only after comparing the actual reopened TXT bytes. `StepVerifier.savedFile` checks filename, byte count and digest against the approved step's immutable arguments. A mismatched receipt parks an effectful task at OUTCOME_UNKNOWN and does not rerun it. PDF structural evidence remains distinct and does not prove text.
- Same 66 tests: 64 passed and two failed before; 66/66 passed after, zero skipped, with the actual native save and PDF sources compiled against SDK 35. The independent Android storage case `FileWriteProofAcceptanceTest.aRealWrittenTextFileProvesOnlyTheMatchingPlan` was added but not executed locally; no owner files used.
- This batch covers approved planned TXT writes, not arbitrary documents, semantic goal attainment, exact targets for all tools, or Android rendering. The general task state model can still record a completed execution containing unverified steps; do not close EAG-006 or EAG-019.

## Batch 16: preserve a good encrypted backup across provider write failure (EAG-009)

- Parent `306b7ddd1b2c7db942e1cc888c05db1c80ba3dba`. `MemoryBackup.autoBackup` previously opened the one known backup directly in truncate mode and did not reopen it, even though a SAF provider may return partial data.
- `MemoryBackupSlots` picks between A/B in the namespace of the current backup salt, authenticates and parses an existing candidate before choosing the other slot, then reopens the newly written file and verifies ciphertext plus decrypted contents. The latest authenticated copy is not written to; temporary inability to read from a provider aborts instead of assuming the target is free. Legacy and old-passphrase generations are left untouched. Backup access was exercised only with synthetic data.
- 38/38 focused JVM tests, no skipped, including three fault-injection cases for interruption/partial bytes, provider read outage/rotation, and tampering or malformed input. The real SAF adapter compiled against SDK 35; these tests use an in-memory provider substitute. Android SAF, cloud sync and device acceptance remain untested.
- This does not change multi-store restore, guarantee remote persistence, or expand backup scope. Passphrase rotation may leave an older pair on disk by design. No files in the owner's actual backup location accessed or changed. No merge or release.

## Batch 17: reject malformed restore inputs before writing; expose partial failure (EAG-010, partial)

- Parent `9b7df7d6e48a603142ca80d0314dd9b9e5a2457d`. The restore previously merged facts and summaries before parsing the conversation section, coerced invalid sections into empty ones, and returned a merged summary count even when the write failed.
- `MemoryRestoreInput` bounds and validates the input format, rejects duplicate IDs and invalid included sections, and decodes the late stores before any mutation or lost-device-key recovery. Legacy absent sections remain absent; blank valid snapshots do not reset the key. Restore surfaces exceptions with the stage and clearly warns that earlier stores may have committed. `SessionSummaries.mergeFrom` no longer claims a write when durability failed.
- 41/41 isolated memory/store JVM tests, zero skips. A malformed late store with an otherwise valid fact section is rejected, and forced disk failure can't return a merged count. The full Android restore was not run. This is not all-store atomicity: a crash or a later IO failure can still leave earlier commits, and a properly coordinated recovery journal remains required. No key reset or backup of owner data performed.
- Added directly named `FileWriteProofTest` of actual SHA-256 output, UTF-8 and same-length distinct bytes. Quality runs 47504629023 and 47504746614 rejected the absence of this matching test (though behavior was covered by TaskRunner). No quality rules suppressed. Build run 47504629000 failed separately before tests on Maven HTTP 429. Require the new exact-head CI results.

## Batch 18: filter known secrets from backup metadata and nested records (EAG-015, partial)

- Parent `4b12af8d50311f3047a08177c14144522e7ed1ba`. Previously only message bodies and raw replies were filtered; backup titles, serialized verification/links, summaries, fact histories and project records could retain secrets. Files referenced by local-only attachment paths cannot be restored on another install.
- `BackupSecretValues` applies the existing filter and explicit credential labels/query fields to nested JSON values without changing typed structure or structural IDs. `MemoryBackup` uses it for sealed output and for the optional readable text representation. No changes to on-device records, provider grants, older backup files, or model conversations.
- 44/44 isolated memory/store and digest tests, no skipped, including known secret fixtures in seven different metadata/record paths and a structural-copy test. Does not prove unknown secret recognition, sanitizer behavior on every storage/recall/restore route, or one unified privacy guarantee. Real Android backup/restore providers not exercised.

## Batch 19: isolate temporary-chat data and tools from durable context (EAG-016, partial)

- Parent `4838ac5ecfcfdd8cdf78745217c529d02901b1eb`. Temporary turns skipped after-turn writes but still inherited saved confirmed facts, summaries and the global modules. Attachments could still be copied into durable documents. The temporary research ledger previously wrote a scratch file.
- `ChatTurn` has a separate temporary path without stored facts or summaries, with an explicit public research, clock and arithmetic allowlist; `NativeToolOrchestrator` cannot consult enabled/global modules on this path. `CleanChatScreen` rejects new imports in temporary mode, avoids persistent message saves and follow-up model requests, and disregards results from a previous session. Temporary citations use a RAM-only ledger, distinct from the saved ledger, with no new scratch file.
- Three targeted JVM cases pass: saved-vs-temporary session, allowlisted tools, and source ledger no-read/no-write isolation. The scripted enabled-module dispatch test and actual Android import/lifecycle/voice tests were not executed locally. No provider or real Android account was used. Temporary is not a promise that an external model or research service will delete a request. Keep EAG-016 open pending runtime audit.

## Batch 20: first-pass verification and an honest transition for unverified tasks (EAG-006/019)

- Audited exact parent `fa1ad7819ef00a0a25a3b003f959098aec2eacb8`. Workflow 47505223305 and quality 47505223375 passed. Verified artifact digests against GitHub: JUnit 15925699616, Lint 15926566963, debug APK archive 15925774552. JUnit: 1,272 passed, no failures/errors and one skipped live provider exam (not a complete pass of all cases). Lint: zero errors, 27 warnings, two informational. Exact names for temporary-module isolation, oversized approvals, backup fault injection, schedule read-back and file proof ran in this CI.
- Re-ran six isolated JVM suites at the same source: 66 / 44 / 32 / 15 / 14 / 3 passed, no skips in the focused executions. Suites overlap and do not replace Android instrumentation.
- New defect found: `TaskRunner.finish` logged `VERIFIED` immediately when every tool ran, even when a step had only opened an Android dialer. `StepVerifier` also treated a loaded empty plan as complete/verified. Now the store records `FINISHED_UNVERIFIED` for successful execution without proof and checks the same loaded task under the commit guard; empty plans cannot satisfy final verification. Public completion state and the dependency approval requirement did not change.
- Same 68 focused JVM cases: 66 passed, 2 failed before; 68/68 after, 0 skipped. `TaskRunnerTest.anOpenedDialerDoesNotLabelTheCompletedTaskVerifiedOrUnlockItsDependency` and `StepVerifierTest.anEmptyLoadedTaskIsNeitherVerifiedNorCompleted`. The dialer is simulated, not a real external action.
- Await exact CI on this implementation and independent Claude re-test. EAG-010 still commits stores sequentially (see `MemoryBackup.restore`); EAG-023 still lacks a one-shot bound pending acknowledgement. EAG-001 signing remains NO-GO. No merge, release, user data transfer, or live provider.

## Batch 21: reconcile dependency and goal-review tests with valid plans

- Exact full CI 47505932258 on `7d98bd6239cc0add4735668a7c4358122be4e2da` failed four tests: `GoalStoreTest.recoveryAndConfirmationAreVersionSafe`, `GoalStoreTest.statusFollowsTheCurrentPlanOnly`, `TaskOrderTest.aTaskWaitsUntilEveryTaskBeforeItIsDone` and `TaskOrderTest.anUnprovenResultWaitsForHisConfirmation`. All modeled their positive, verified task as an empty task. The store already requires 1..MAX_STEPS on both creation and read, so the earlier tests accidentally depended on Kotlin's vacuous `all` truth on an invalid in-memory fixture. This was a real CI test failure, not a dependency download problem.
- Updated only the positive fixtures to represent actual DONE, verified steps, preserving their original assertions. Added two negative tests to prove that a COMPLETED marker without any step cannot pass goal review or release a dependency. No production logic reverted, no deleted tests, no weakened conditions.
- Local reproduction including the four tests: 75 pass / 4 fail on Batch 20; 81/81 passed, zero skips on this change, including the two new negative cases. Require exact full CI on this commit independently. No merge, no release, no live provider.

## Batch 22: a prior alarm order is not an approval (EAG-023, scoped)

- Parent: `aadc6ae1d3f99a9ebef978a9e8e30a50ae020762`. Independent run 47509235959 on audit head `5f9194bc` recorded two intercepted clock intents when an unbound affirmative reused a previous order at the same time. That observation was logged, not asserted; it did not observe a real clock entry.
- Treat bare acknowledgments as non-authorizing unless a future explicit approval mechanism binds a specific pending operation. Keep exact argument binding and explicit time corrections. Atomically consume the native alarm dispatch slot on the current request after validation, before calling Android. A second attempt in that request is refused; a new explicit request for the same time is still permitted.
- New assertions on five acknowledgment variants, concurrent dispatch claims, one actual intercepted Android intent per request, rejection of wrong arguments without consuming the slot, and a new explicit same-time request. Prior positive assertions for unbound affirmatives now assert refusal; all wrong-time/label/correction checks remain. The old external audit's expectation that a bare yes authorizes a matching time is intentionally superseded and its branch untouched.
- Targeted JVM: 26 passed / 1 new failure against the parent, then 28/28 on this revision (zero skipped). Android test is added, not a phone or emulator pass. No durable deduplication across independently reconstructed requests, no real clock read-back, no shared pending approval mechanism, no APK release, and no signing migration. Independent audit remains required.

## Batch 23: refresh the active target before writing to an editable control (EAG-004, partial)

- Parent `b5243eed72643b1f711c4743787348ab9541ee4a`. The indexed text action used to perform ACTION_SET_TEXT directly on the stored node. It did not call the freshness validation already available for taps.
- Tap and text now validate the selected snapshot element against current root/window, node package and window, refreshed element identity/geometry, visibility, enabled state, password state, and Stop before dispatch. Type additionally requires an editable field and strictly typed input within published bounds. Once an action is dispatched, that snapshot is consumed. Unknown text outcomes explicitly warn against blind retry.
- Four new deterministic tests for the freshness contract plus seven unchanged tap tests passed in the isolated JVM (11/11). App-side Android source compilation against API 35 with lightweight ancillary shims is a compile check, not proof of accessibility behavior. Run functional Android instrumentation with controlled synthetic UI before independent closure.
- Not a complete snapshot lease across concurrent turns or protection for all unindexed gestures. Android does not make the final system check and remote UI dispatch atomic; residual TOCTOU and device-specific node behavior remain. No live multi-app control or owner device tests performed.

## Batch 24: exclude private stores from Android system backup (EAG-005/007, partial)

- Previous manifest disabled Android backup but omitted the legacy fullBackupContent rule and only excluded three domains per modern section. The exact prior Lint report flags DataExtractionRules at the manifest.
- Keep allowBackup=false, add complete legacy rules and explicitly exclude Android's nine documented domains for modern cloud and device transfer. This does not touch Eagle's user-initiated passphrase backup, does not migrate any data and does not affect signing.
- Added a mandatory XML policy check to the existing quality workflow. It rejects the parent for missing legacy and modern domain exclusions and passes on this change. Android aapt2 compiles the two resources. Lint result for this precise commit and device-vendor transfer are not assumed. Private context sent by tools/model providers remains a different, open part of EAG-005.
- Reference: https://developer.android.com/identity/data/autobackup#XMLSyntax

## Batch 25: enforce the current Stop before chat preparation (EAG-021, partial)

- Parent `690451e8ef16ed62b7db1f9b453f90a27d1757b7`. The coroutine gate subscribed to a future Stop but did not reject an already-stopped request. Attachment preparation ran before entering that gate.
- Read saved Stop before deciding chat resume; register cancellation before starting work, refuse initial stopped state, and move attachment pre-processing inside the same gate as the chat turn. Automatic suggestions also respect Stop. Explicit resume still uses the existing owner-only path; stopped chat displays how to resume instead of starting a provider call.
- Targeted JVM: 18 passed / 1 failure with the new regression on parent, 19/19 on fix, no skips. Existing in-flight cancellation test remains. This does not prove cancellation of all blocking work, Android effects, voice, scheduling, worker leases, or all network providers. No external effects executed.

## Batch 26: focused Android acceptance for the remediation candidate

- Adds Android 14/15 runs on standard hosted runners, for this remediation workflow's push and deliberate manual runs. Existing full-suite workflows and acceptance assertions are unchanged.
- The selected tests cover the rendered production chat input, already-stopped attachment preparation, intercepted alarm intents and unchanged file/approval acceptance. Guest airplane mode and disabled Wi-Fi are checked; the test suite receives no provider credentials. Test APKs are built at the same source commit by the instrumentation job, not asserted to be identical to the standalone artifact.
- Results must be read from the exact Android workflow and XML. No live phone or production release acceptance follows from this workflow.

## Batch 27: preserve post-turn processing inside Stop scope

- Full CI 47516249165 on Batch 25 caught a dangling Kotlin post-turn expression after refactoring; exact head did not compile. Move that existing hook inside the bounded request, keep the actual prepared prompt, skip it in temporary or stopped sessions. The hook still runs on ordinary successful turns.
- This restarts the scoped Android checks through a relevant source-path trigger. Require the exact build and focused Android results; local policy tests alone are not sufficient.

## Batch 28: durable forward recovery for interrupted memory restore (EAG-010, partial)

- Parent `2b95ba1be21add2c36df22790aeca44307717692`. Previous restore could commit the first stores and fail later without a durable way to identify the same source or track progress. The UI misleadingly asserted nothing changed for some errors.
- Journal only a version, hash of the selected backup bytes and committed-stage cursor, no backup contents or credentials. Sync the checkpoint before any normal store merge and after each completed merge. Reopening with another or unreadable checkpoint fails closed; only the owner's explicit re-selection of the identical backup resumes. Handoffs between a store write and checkpoint may repeat that store's idempotent merge. Automatic backup is blocked while a checkpoint remains; the memory screen reports incomplete recovery and requests re-selection, without claiming no earlier state changed.
- Isolated JVM: 47/47, including five new tests, real sealed fixture storage for facts/summaries/projects, interruption before and after store writes, reopen, wrong input, corrupted checkpoint and unavailable journal location. Existing restore preflight tests unchanged. These do not prove Android SAF, actual process death on hardware, an atomic rollback, no visibility of partial state to other readers, or safe key-loss migration. No user file moved or restored by this change.

## Batch 30: inline read-only details, so approvals do not replace a separate Android window

- Exact run 47516540604 on 2b95ba1: API 34 passed 10/10; API 35 passed 9/10. API 35 rendered the launcher and passed alarm, Stop and direct refusal. The failure was `newApprovalClosesReadOnlyDetailsBeforeAnySecondWrite`. Its JUnit stack shows Compose dialog disposal calling LifecycleRegistry.removeObserver off the main thread when switching from details to the second approval. No evidence of a second unauthorized write; no inference that this can only occur in test.
- Make the read-only details a bounded, expandable section inside the workspace card, not a second native dialog. Preserve the exclusive real approval, exact gating and existing end-to-end assertions; add that expanded details are not inside a dialog. Scope and trigger checks on API 34/35 are unchanged or expanded, not weakened.
- Verify the exact new emulator run before calling this accepted. This patch does not diagnose earlier unrelated timeouts or prove behavior on Realme.

## Batch 31: explicit consent on private photo analysis upload (EAG-003/005, partial)

- Parent `7d2cbc72c0b08f1d729e7ea1b200c1ab79e47a16`: `photos_describe` was marked read-only in module permissions and treated as reversible in the action gate although it uploaded gallery bytes to a remote provider.
- Treat the tool as externally consequential and require a foreground request with an exact-payload approval. The owner sees Google Gemini, the names/IDs/albums, the question and snapshot digest. The body is prepared as an immutable string before the prompt and those exact bytes are used after approval. Stop, denial, changed approval arguments, missing gallery inputs or absence of foreground consent fail closed without transmission. Buffered sources are bounded and cancellable between reads. Other paths still require their own review; thumbnail display, provider retention, authorization before other photo mutations, and full Android UI behavior are not proved.
- Results from the photo tools are marked private and untrusted for the existing constructed-URL and memory guards. This is not a complete outbound isolation contract for every provider or for web queries.
- Three JVM tests exercised the actual session approval object and fake transport: denial, body snapshot identity after source mutation, Stop and changed authorization payload. Scoped Android source compile against API 35 used ancillary transport stubs only. No real photos, account, key or provider calls used.

## Batch 32: require consent for a search query derived in a private-data turn (EAG-005, partial)

- Parent `10fe8de42c4c78c9e1166439abcf68bbfbeb6547`. The native orchestrator already checked constructed page URLs after reading private data; it let public-search calls run without such a gate even after successful private tool results or when the prompt contained an attachment.
- Apply an explicit approval before native search dispatch when that existing private-data flag is set. Show the actual redacted query and possible providers (Tavily, DuckDuckGo, Wikipedia). Invalid or additional fields are denied rather than allowing hidden values. A denied search never reaches its native tool; public search without that flag is unchanged.
- Local JVM subsets: 12/12 policy/classification tests and 18/18 session/photo approval tests. Added a full orchestrator regression using fake tools and no network. This does not prove all turns that contain private data are correctly labeled, and does not cover the separate direct deep-research runtime or the primary model context.

## Batch 33: require actual named JUnit results, not just a successful Gradle command (EAG-008, partial)

- Parent `e3e04a2a1386163e8bc71417bcb00221181927a4`. The previous quality gate counted test annotations; the build and focused Android workflows did not check that reports contained all required cases or that they passed rather than skipped.
- Verify emitted JUnit XML in required steps. Reject empty or missing reports, missing or duplicate test IDs, inconsistent outcome totals, failures/errors and unexpected skips. Unit CI explicitly permits only the existing live-provider exam to be reported as NOT TESTED; the focused Android runs allow zero skips and require each of the ten named tests.
- Five synthetic validator cases passed locally. Replayed archived reports: unit 10fe8de 1,292 pass plus the exact live skip; Android API34/API35 10/10 each on verified ancestors. The known API35 9/10 report at 2b95ba1 is correctly rejected. Maven HTTP 429 at e3e04a2 happened before tests; not represented or accepted as a test run.
- This gate verifies report integrity and execution of critical named cases, not comprehensive behavioral coverage, a passing live provider, physical-device results, or independent acceptance.

## Batch 34: protect explicit-memory trash decisions during interrupted writes (EAG-011/013, partial)

- The existing explicit-note trash path changed the in-memory lists before the writes had succeeded, and a duplicate left between the two writes could be recalled after restart.
- Continue using the existing storage formats. A persisted trash entry hides any duplicate active entry, including after reopen. No in-memory trash change before that write succeeds. Restoring an entry stays hidden until the trash update is durable. Emptying current trash first flushes the filtered active list so an old active copy cannot reappear.
- Fault fixtures block the exact temporary-file write independently for active storage and trash storage; verify same-session and reopen behavior, retry, and no reactivation after emptying. This is not a cross-store transaction: a failed cleanup can leave two physical copies, and encrypted previous versions and backups retain their existing retention semantics. No real user files used or transferred.
- A read of the current trash ledger now fails closed on damaged bytes, a missing primary with a previous version, or an unavailable key; it does not use an older trash ledger or replace the file. JVM fixture suite pre-change 47 pass/4 fail, changed 51/51, including unreadable-trash denial with unchanged disk evidence. The full CI and physical-device/backup coverage remain separate.

## Batch 35: do not mark an explicitly contradicted claim as sourced (EAG-017/018, partial)

- Parent `41571fbf740af255077308b9e580630eb352ac9e`. A genuine quote could be accepted as support for its opposite: the numeric check is vacuously true for a nonnumeric claim, and unchanged numbers alone cannot detect negation.
- Add a narrow veto for same-word clauses with opposite explicit English, French or Arabic negation, including cases with matching numbers. Scope is intentionally exact: no synonym or translated entailment, no cross-source truth ranking, no broad claim that every unsupported nonnumeric statement is detected. Incidental qualifiers and an unrelated negated clause do not create support or contradiction.
- Targeted JVM regression: 28 pass/2 fail on parent, 33/33 after correction (two end-to-end verifier cases with multiple linguistic fixtures, plus three narrow-rule cases). Static synthetic source text only; no live model/provider, no claim of independent multilingual verification.

## Batch 36: bind photo destination evidence to the exact requested set (EAG-019/006, partial)

- Parent `3fa515c77f7cc03b5913b033d823b7d9f5279189`. A persistent photo-move step could accept the correct count for the wrong photo set or album; the workspace checked the album and count but not the set identity.
- Bind the same strict positive MediaStore IDs (order-independent digest) and normalized destination to the read-back receipt, and check that binding in both persistent verification and live workspace. Keep missing or different bindings unconfirmed; when the original arguments are absent report that read-back was reported, not goal verification. Existing exact partial reports remain partial; no retry is enabled by this change.
- Same-count regression: 76 pass / 1 fail on parent, 77/77 after the change. The native sources compile in isolation against Android API 35 using unrelated-service shims. An existing app-owned synthetic MediaStore Android fixture now checks original and wrong-set bindings and is an eleventh required API 34/35 case. Exact Android workflow still needed.
- No real photo upload or movement, no new gallery permission, no changes to Android's existing move approval. The binding does not prove cryptographic image-byte readback or same-effect verification on Realme, and does not close all goal verification.

## Batch 37: preserve explicit notes and their trash in encrypted portable backups (EAG-014, partial)

- Parent `bf3792e7fe51e6d0ab4ebc1c34772f3ccfd39b33`. The existing export of facts, summaries, chats and projects omitted the separate live and trash files of explicit memory. A prior one-time import into facts is not a round trip for that store.
- Version 2 adds an authenticated explicit-note section with active and trash lists, stable IDs and dates. Read both authoritative files under the same memory lock, refusing unreadable/conflicting primary records rather than writing an apparently empty backup. Detect a sensitive label/value pair even when separated into JSON fields. Full v1 readers remain supported in this build; v2 notes require an encrypted backup and v2 decoding. Invalid v2s are refused before backup-slot writes; known-good v1 remains available while the v2 slot is written/verified.
- Restore preserves local active/trash decisions for known IDs, does not revive local trash, retries without duplicate records, and checkpoints the fifth stage separately from v1's four stages. If a device key is already lost, v2 restoration on that profile is refused before touching existing stores. No task execution state, keys, or pathways for automatic replay were added.
- 57/57 scoped JVM cases (six new) including encrypted synthetic round-trip, split credentials, corrupt source, duplicate records, prior-slot protection and interruption before the fifth stage. No real user data was exported or restored. Physical Android/SAF, system-kill recovery, complete backup coverage and EAG-010 transactional rollback remain unproved. No migration or signing change is authorized by this commit.

## Batch 38: bind uncertain task decisions and late replies to the attempt (EAG-020/021/024, partial)

- Parent `a562bd8b1a0128e530848084292468ca4cc60786`. A stale card could reconcile an updated uncertain step, and a late completion could settle a newer attempt using the same worker name.
- Guard reconciliation and manual result confirmation against the exact card snapshot under the store lock. An uncertain-effect retry clears both plan and step approval fingerprints and does not confirm anything. Guard step settlement and interrupted-step recovery by running state, position, lease, lease time, and step snapshot. Hold legacy running consequential steps without a live lease as unknown after timeout.
- Scoped regression suite: 73/73 isolated JVM cases with four targeted regressions. Three cases also failed under the old behavior before correction. Synthetic store and controlled executor only; no real external effect was attempted.
- This is not a durable anti-rollback fence across restoration of a valid older primary, universal cancellation of an already dispatched effect, independent confirmation of a real tool result, phone acceptance or release approval.

## Batch 39: show fact-write failure in the memory dialog (EAG-011, UI evidence pending)

- Parent `ef3b6d09c6c1f3c703a9334c8e70addb6666d3fe`. The memory editor kept drafts when a fact write failed, but the failure text was a transient Toast that the previous audit could not verify.
- Show the exact bilingual failure message in the visible title area of the dialog instead. Keep the draft and persisted value unchanged on failure; only a successful fact write clears the notice. Separate backup/restore status is unchanged.
- Two required Android checks, extended from Claude R4 `b58d7d4e`, inject a missing device key for synthetic facts. They assert the visible message, retained draft and unchanged committed record after failure, and no residual error after explicitly retrying successfully. Run on API 34/35, no skipped case accepted. No real data, transfer, or release approval.

## Batch 40: preserve generated note identifiers during encrypted backup verification (EAG-014)

- Parent `0375e549113243936d606a144a7101ad6bc0664a`. Exact unit run 47522779472, JUnit 15933038862, failed at `ExplicitMemoryBackup.kt:36`: a randomly generated v4 UUID could be classified as an account number by the generic free-text secret masker. The encrypted file could fail its format verification even though the note and key were otherwise valid.
- Recognize generated canonical v4 UUIDs as opaque identities and preserve them exactly. Keep conservative validation for other legacy tokens and reject unsafe identities during both serialization and decoding. Labels and note values, including split credential labels/values, still use the same secret filter. No migration or format change.
- Two deterministic regressions: the numeric-heavy canonical UUID round-trips, and non-UUID credential-shaped or invalid identifiers are rejected. Both failed on the old codec and passed with the new codec in an isolated JVM harness using the production secret masker and JSON methods. Full CI and phone behavior are separate.

## Batch 41: hold local prompt memory during incomplete restoration (EAG-010, partial)

- During an active or interrupted multi-store restoration, do not insert those potentially mixed records into the automatic local memory block or confirmed-fact brief. Hold automatic local fact learning as well. Reads do not wait behind an active restore: continue without the extra memory. Use the same restore-specific exclusion for the whole projection, including explicit-note compatibility import, and restoration; ordinary automatic backup does not take that exclusion.
- 3/3 isolated JVM cases pass. Tests inject failure after one committed stage, hold callbacks during a separate active coroutine, resume the same backup, and verify that a failing local projection releases the exclusion.
- Not a cross-store rollback or universal data quarantine. Direct store access, explicit owner UI, other tools, and already-started network-based memory work are outside this patch. No claim of transaction completion, real data movement, or phone acceptance.

## Batch 42: reject replay of a recorded task attempt from an older task snapshot (EAG-020, partial)

- Right before dispatch, recheck that the running attempt is still the current lease and exact step. For consequential tools only, record the attempt number under a digest of the task and step identity in a separate encrypted file before entering the executor. Read back the record and sync the directory. A stale attempt, a damaged or unavailable record, or a repeated attempt cannot dispatch.
- No tool arguments, recipients or output are in this file. Do not fall back to a previous dispatch record or evict existing marks automatically. The Android backup rules exclude this private state, and the portable memory format does not restore it. A private task snapshot alone cannot rewind the record.
- The task is held for review, not reported as stopped or successful. Explicitly marking that it did not happen still requires a fresh approval for a later attempt.
- Scope: records attempts through TaskRunner after this upgrade, not native direct calls or historical effects, not rollback of both files, not proof of a real downstream effect or universal stop. Synthetic executor only.
- Isolated JVM suite: 46 passed and both runner regressions failed on the prior dispatch path; 48/48 passed with this change. Tests use a synthetic software key only and no external tool calls.

## Batch 43: make restore-destination preflight read-only (EAG-010, partial)

- The previous preflight used regular store openers that can fall back to older data, rename damaged files, or migrate legacy history before the restore journal starts. The legacy restore path could also rotate a lost device key on this profile.
- Inspect the four main destination primaries directly, before acquiring any store for mutation. Hold on bad/unreadable records, unresolved AtomicFile history recovery, or a missing primary with recovery evidence. Never rely on a previous file to approve a restore. Refuse in-place restore on known key loss rather than setting local stores aside and rotating the key. A clean destination remains supported.
- Synthetic checks cover a clean/readable destination, a malformed late store with a good older copy, unresolved recovery artifacts, and a sealed destination that cannot currently be opened. No rollback claim, owner data or signing changes. A direct concurrent writer and legacy history preferences outside these primaries are separate paths.
- 9/9 isolated JVM destination and journal checks passed, including four new destination fixtures. Android installation and storage-provider integration remain separate.

## Batch 44: recheck Stop at task handoff, and verify the replay fence on Android (EAG-020/021, partial)

- Foreground and WorkManager use a live Stop flag as well as their initial snapshot. Check it before reserving the dispatch and again after durable reservation, immediately before entering the executor; observe coroutine cancellation there too. A stale callback cannot pause a different attempt. For a consequential running step, keep the conservative held/unknown state rather than promising an effect was canceled.
- Add a JVM case where Stop changes only after reservation, plus an Android case with an actual encrypted dispatch record and a local cache fixture. The Android test replaces only the task snapshot, verifies no second append, and is required on API 34/35. No external tool, live provider or owner data is used.
- Does not guarantee atomic propagation of the stop flag after the final check or cancel an effect already handed off; native, scheduled and voice entry points stay separate.
- Isolated JVM task suite: 48 passed and the new late-Stop regression failed against the previous path (test-only environment adapter); 49/49 after correction. Android acceptance pending.

## Batch C-01 (Claude, branch fix/partial-remediation-002-022-023): one catalog of stores; backup carries every owner data store (EAG-014)

- Parent: reviewed head `087b11a2` (reviewed branch untouched). Implementation head `df163b18`.
- `StoreCatalog.kt`: every persisted file and preference store, one class each (backed up / excluded with reason / secret / export). Guard tests fail when the source names a store that is not catalogued, including preference names declared through constants, and when the backup carries anything outside the backed-up class.
- `BackupExtras.kt`: the encrypted backup now also carries the usage ledger, the source ledger (addresses carrying a secret are left out), the improvement log (masked) and decisions, and owner settings (voice mute, voice recognition and answer, cut-in, portrait). Format version unchanged; older readers ignore the section. The whole section is validated before any restore write; restore only adds what the phone lacks, and a repeated restore changes nothing.
- Excluded with reasons: task, goal, background, schedule and stop state (replay, EAG-020), module enablement (owner re-confirms tool grants), incidents and audit trails (this phone's diagnostics), beep mute, notification prompt state, voice metrics, app lock, keys and backup credentials.
- Evidence: JVM run [47541910996](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47541910996): 1,357 pass / 0 fail (BackupExtrasTest 6/6, StoreCatalogTest 4/4). Emulator run [47542366693](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47542366693): Android 14 49/49 and Android 15 49/49, including `BackupExtrasDeviceTest` (real restore path, real Keystore key, real preferences) on both.
- Still separate: single encrypted database (plan step 3, owner sign-off), unified retrieval (step 4), owner phone test of a backup made on one phone and restored on another.

## Batch C-02 (Claude): one encrypted memory vault and one memory search (plan steps 3 and 4, owner-approved 2026-12-05)

- Implementation head `44dc55ed` on `fix/partial-remediation-002-022-023` (reviewed branch untouched).
- Step 3, `EagleVault.kt` / `VaultMigration.kt` / `IgnacioApplication.kt`: one SQLite database (`eagle_vault.db`, platform SQLite, no new dependency, no build setting change) holding the eleven owner memory stores as records sealed with the existing device key; previous version kept per record; unreadable records moved to a side table, never deleted. `SecureJson` routes those stores; task, goal, background, schedule, stop and dispatch-fence state stay in their own files (EAG-020 durability unchanged). The vault opens at process start, before any screen, worker or receiver. Existing files move in one transaction, are read back and only then renamed `.migrated-…`; without the key nothing moves; a failed transaction leaves every file in place.
- Step 4, `MemorySearch.kt`: one search over saved notes, facts, projects, summaries, past conversations and sources read; each kind is ranked on its own and kinds are interleaved, so a large store cannot hide a small one. `recall` gains `query` (results under `related`, still private and untrusted). Saved notes are searched on every turn and enter the memory context; before, notes saved after the first migration never did.
- Defect found by the emulator, fixed: the test reset rule cleared chat history by deleting files (run 47544636884: 37 failures per API). No production path resets memory that way.
- Evidence: JVM [47545395852](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47545395852) 0 failures; emulator [47545395968](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47545395968) Android 14 52/52 and Android 15 52/52, including `EagleVaultDeviceTest` (real database holds no readable text in db/journal/wal/shm, chat saved in the vault, real migration with the Keystore key) and `BackupExtrasDeviceTest`.
- Still separate: owner phone test of the first start after update (migration of real data), and of a backup made on one phone restored on another. The renamed `.migrated-…` files are kept until that phone check passes.

## Batch C-03 (Claude): independent review of batches C-01 and C-02

Re-read the full production diff (087b11a2..HEAD, 20 files) as a reviewer; each finding has a regression test.
1. Corrupt vault database was deleted by Android's default handler (total silent memory loss). Fixed: non-SQLite file moved aside before opening; corruption found while opening moved aside by the handler and the open retried once; bytes always kept. The first fix closed the database inside the handler and broke the open; its own emulator test caught it (run 47547587721). Two emulator tests now cover both paths.
2. Usage ledger, once sealed, could throw to the usage card when the key is unavailable (app crash). Fixed: shown as no count, reported incomplete, write over the record still refused.
3. A damaged source ledger silently stopped every later backup. Fixed: that section is left out and marked; the rest is backed up.
4. Saved notes entered the automatic context without the secret gate facts pass. Fixed: secrets never enter; sensitive notes only when relevant, as for facts.
5. Restore message wrongly mentioned a held checkpoint when only ledgers and settings failed. Fixed.
Checked and found sound: single-process app (no cross-process database use), backup callers catch failures, no production path resets memory by deleting files, task/schedule/stop/fence state untouched.

Evidence on head `2b59451c`: emulator [47551011422](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47551011422) Android 14 54/54, Android 15 54/54; JVM 1,379 / 0. Earlier runs on `e80dce1d` (4 runs, 8 jobs): 4 jobs clean, 1 dependency-download failure before tests (the emulator workflow now uses the approved CI mirror), 3 jobs with one different UI test failing each: LiveWorkspace (root cause found and fixed on fix/remediation-claude-approvals, not on this branch), PersistentTaskVisibility (task store, untouched here), DeepMemoryFailedWrite 1 of 7 (cause not proven; the test now logs the full UI tree if it fails again). The vault and backup device tests passed in every job that ran tests.

## Batch C-04 (Claude): EAG-002, EAG-023, EAG-013, EAG-020, EAG-022 completion

Head `11229f25` on `fix/partial-remediation-002-022-023` (reviewed branch untouched).
- EAG-002: a tool result counts as success only as one JSON receipt object (plain text, lists, truncated or concatenated payloads never succeed); web search reports an invalid query and unavailable providers as explicit failures instead of empty successes; deep research applied no receipt rules at all and now uses the same classifier as chat. The long-task engine already labels unproven results EXECUTED (unchanged). All 24 native tools return JSON receipts (inventoried).
- EAG-023: one-shot pending alarm approval. An alarm requested without an exact time records ONE offer bound to the exact time, label and the owner message it answers (10 minutes, never persisted). Only a plain yes in the next message approves it, and the offer is taken atomically before the clock intent: a repeated yes sends nothing. A new explicit order for the same time is not blocked; a bare yes without an offer still authorizes nothing. Residual: Eagle's question to the owner is model-written; the tool's message gives the exact wording to use.
- EAG-013: summaries of trashed conversations were searchable through the unified search added in plan step 4 (regression found and fixed); they return when the conversation is restored. Policy recorded: facts the owner stated about himself stay in memory when a chat is trashed and are removed from the memory screen; a request already running keeps the context it was given.
- EAG-020: Android crash-window tests capture the task file and the sealed dispatch record at the crash instant (after the effect, and before it), put them back and reopen with a fresh store: recovery holds the step OUTCOME_UNKNOWN, nothing runs on its own, the effect happened once. Chat-path tool calls are not persisted as tasks and are never resumed automatically.
- EAG-022: Android tests read Android's own alarm table: the entry is registered at its exact instant, re-planned at the same local time after a time zone change, actually delivered while the device is in forced deep Doze, and a cancelled entry's late alarm queues no job while its late job records nothing. Exact alarms are granted on Android 13+ through USE_EXACT_ALARM; the inexact fallback exists only for Android 12 and cannot be reached on these emulators. Reboot delivery is not exercised on CI.
- Evidence: JVM [47554351568](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47554351568) 1,386 / 0. Emulator on `11229f25`, three runs [47554361705](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47554361705), [47554377668](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47554377668), [47554394107](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47554394107): Android 14 and 15, 62/62 in all six jobs. Control experiment on base `087b11a2` with only the CI change (branch `audit/claude-base-087b11a2-suite`), three runs: 47/47 in five jobs; one job failed `LiveWorkspaceAcceptanceTest` (root cause found and fixed on `fix/remediation-claude-approvals`, not yet on this branch). `PersistentTaskVisibilityAcceptanceTest` failed in 2 of 14 earlier jobs on this branch and in none of the six controlled ones; its data source (task store) is untouched here; cause not proven.

## Batch C-05 (Claude): independent re-audit of batch C-04

Re-read the C-04 production and test diff; each finding verified against the code paths the app really takes.
1. EAG-013, defect in my own fix: chats pass their last 10 messages, so a summary is keyed by the first message of that window, not the chat's first message. Summaries of longer trashed chats stayed searchable, and summaries of chats deleted for good were orphaned but searchable. Fixed: a summary is searched only when its key is a message of a chat that is not in the trash. Tests: 16-message chat, middle key, orphan (JVM and Android).
2. EAG-022 test was too loose: it searched a large dump block (other apps' alarms, statistics) and accepted a local date string that could match an old, unreplaced alarm. Now it reads only this app's RTC_WAKEUP header lines. Run evidence: before the zone change one alarm at 1796561640000, after it one at 1796529240000 (exactly 9 hours, the old one gone); the cancelled entry's alarm present before, absent after. The Doze test restores the previous deviceidle state and leaves no missed reminder for later tests.
3. EAG-023: the Android test called the alarm tool directly; a JVM test now covers the action gate in front of it (yes passes only with a live offer that it answers, never unattended, never for another tool). No approval card applies to set_alarm.
Checked and sound: all 24 tools and their wrappers return JSON receipts; the classifier receives the raw output (no truncation) and does not use arguments, so its use from deep research is safe; crash-window tests restore exactly the crash-time task and dispatch files.
Pre-existing defect found, not in my scope and not changed: conversation summaries never accumulate. Because the chat passes a 10-message window, every turn after the tenth message creates a new 2-message summary under a new key; early parts of long chats are not summarised as a whole and the store grows by one summary per turn.
Evidence on `f1e826af`: JVM [47624219015](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47624219015) 1,387 / 0; emulator [47624224460](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47624224460) and [47624218881](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/47624218881): Android 14 and 15, 62/62 in all four jobs.

## Batch C-06 (Claude): second, deeper re-audit of batches C-01 to C-05

Every change on `fix/partial-remediation-002-022-023` re-read against the paths the app really takes.
1. Conversation summaries were never made and never used (pre-existing; corrects C-05, which said they grew by one per turn). The chat passes a 10-message window while a summary needs a part older than the window, so none was ever written, and the reader looked under a key no writer used. Fixed: the window is matched to its saved chat (by message times, trashed chats excluded); the older part is summarised in steps of 4 under the chat's first message and read back under the same key. Tests: growing-conversation summary, window matching.
2. A restored "voice muted" setting was written but not applied until restart. Fixed: applied at once.
3. Backup of extras accepted a damaged decisions file silently. Fixed: strict read; the section is left out and marked.
4. Tests shared global vault and alarm-offer state between classes. Fixed: reset after each test.
5. The memory context decrypted the chat history twice per turn after fix 1. Fixed: once.
6. Long-task dialog wrote its action error message from inside the background block. Fixed: the block returns the message and the screen writes it.
7. Flaky `PersistentTaskVisibilityAcceptanceTest` (crash "layout state is not idle before measure starts", or dialog content never shown). Investigated on a separate diagnostic branch (`diag/task-dialog-crash`, not for merge): a 30-cycle open/receipts/close/recreate stress test reproduced it in 1 of 4 jobs; added logs showed the dialog's coroutine continuing off the main thread. A device test then proved that under the Compose v1 UI-test dispatcher (Compose BOM 2024.12.01) screen coroutines run on whichever thread drives the test clock, even after an explicit return to the main thread (OffMainThreadTest failed in 5 of 8 jobs, run 47629976659 and three others). On a phone, screen coroutines run on the main thread. Conclusion: a test-harness race, not an app defect; an app-wide change was tried, gave no proof, and was reverted. Lasting fix needs the newer Compose test API (standard dispatcher), which means a Compose version change shared with the UI work; not done without the owner.
