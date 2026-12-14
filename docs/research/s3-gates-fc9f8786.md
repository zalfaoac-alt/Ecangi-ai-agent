# ORDER 18 — S3 gates 7–13 at fc9f8786

Timestamp: Dec 14, 2026, 7:57 PM (Asia/Beirut; order timestamp).
Candidate: phase-selfcheck-s3 @ fc9f8786558e992f42368983c20d414a69e7bd2c.
Android cycle: https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/49319438969 — completed FAILURE, updated Dec 14, 2026, 5:33 PM Beirut (15:33:21 UTC). Both emulator jobs failed on the known baseline; this is not green CI. Scope: independent read-only verification of existing source/receipts. Only this documentation file written. No CI runs, production edits, merge or HOLDOUT access.

## Provenance and original receipts

Compare https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/7acd47e3...fc9f8786: ahead 1/behind 0; only IAAACoreTest.kt modified, +46/-0. Production source unchanged from ORDER 16. Claude's subsequent D3 acceptance with limitation is retained; gates 11–13 below are the broader evidence gates, not a reopening of accepted D3. Source references below are pinned to fc9f8786558e992f42368983c20d414a69e7bd2c; main selfcheck source is app/src/main/java/org/ecangi/agent/iaaa/selfcheck; corresponding JVM tests app/src/test/java/org/ecangi/agent/iaaa/selfcheck.

GPT downloaded all seven archives listed below, independently computed each SHA-256, matched GitHub metadata and checked every ZIP CRC. Parsed actual JUnit testcase elements, not aggregate job status. Both current emulator jobs: 124 total, 113 PASS, 10 FAIL, 1 existing SKIP (MemoryTransferDeviceTest.encryptedTransferAcrossReinstall), zero errors. Both reference jobs: 119 total, 108 PASS, 10 FAIL, same SKIP, zero errors. No new test skip.

| Artifact | ID | Independently verified SHA-256 |
| --- | --- | --- |
| API34 current JUnit | 16773992363 | 78eb452761f9f1366bc36bd6f96e7f70ca0388ba3ee8306330ae8ebbf14dc409 |
| API35 current JUnit | 16773872275 | 240d32045efb36df21a627995710bd525f6712b523cbe7a3a083a241f5058615 |
| API34 logcat/screenshots | 16772072116 | b041af05018dcd7f778278e17dcd36171a71b596c6a6233b73fed8742424b8a4 |
| API35 logcat/screenshots | 16773677307 | 7e1732497a23a4876aa369cc2875e493d7a96f73136ba6fdc5b243b0c2e8f6d5 |
| API34 reference JUnit | 16675761736 | c51ba5d1eaa504e4da1e0ea1521f809306b0d34d68f0bada412d8a1111a2238b |
| API35 reference JUnit | 16675702263 | 87be1381102e54575e07929f02b82e25bd25034623b0e8b83ba11f7ce61f6505 |
| Exact-head JVM JUnit | 16769093321 | 067a78fda101c7a8f8e0a87b91c1a5f3ec709f7aff280da747df908feb6a8bf1 |

JVM run 49317151352 job 151750174391 SUCCESS; 2090 PASS, 0 FAIL/errors, 1 existing SKIP (EagleExamTest.realAgentAgainstTheSpecification). Direct repair isolation test PASS in actual XML. No new CI was initiated for this report.

## Gate 7 — PASS: completion synchronization and no timeout regression

HealthReportAcceptanceTest.kt:176–206 and :207–240 preserve both original UI and clipboard assertions; :188–189,223–224 await the actual suite and read its unique production duration receipt. :245–261 verifies exactly one receipt, actual SDK, correct mode/state, monotonic start/end arithmetic and positive count; :197,234 compare actual report denominator. :264–268 requires non-null Job, joins it and waits for Compose idle, not an extended timeout. HealthDialog.kt:229–265 actual launch/completion/receipt. No production or instrumentation changes in fc9f8786 vs 7acd47e3. ORDER 16 source regression inventory confirmed original HealthReport assertions retained.
Exact original Android XML: both tests PASS on both APIs:
- selfCheckRunsSyntheticFixturesAndCopiesTheActualPartialCoverage (API34 4.035 s, API35 5.034 s test duration).
- localSelfCheckCanBeSelectedAndCopiesOnlyLocalCoverage (API34 4.910 s, API35 4.458 s test duration).
All five HealthReportAcceptanceTest methods PASS per API. These testcase durations are not the suite durations.

## Gate 8 — CLOSED: offline claim derived from recorded execution evidence

Dot's citations are exact and verified. AuditScenarioReport.kt:42–46 does contain a literal sentence, but its selection is evidence-gated, not unconditional or based on LOCAL alone. LOCAL is necessary, not sufficient. observed must be nonempty, rejected == 0, end == COMPLETED, and every observed trial must satisfy noRemoteDispatch(trace). At :20–30, invalid UUIDs, duplicated turn IDs, noncanonical scenario identities and unsupported variants are rejected. At :50–51 and :82–83 both report outputs consume the same derived value. If proof fails the LOCAL sentence is "Local dispatch claim: INSUFFICIENT_EVIDENCE." FIXTURE/LIVE do not receive the LOCAL claim.

AuditScenarioReport.kt:86–99 checks:
- :87–89 trace_complete true; current trace_version, semconv revision and selfcheck purpose.
- :90–92 nonempty actual spans array; event_count equals recorded span count.
- :93–99 every array entry is an object; event_index equals its actual index; event_kind TOOL_ATTEMPT; operation execute_tool; tool arithmetic; sequential native call ID; dispatched true. A recorded MODEL_ATTEMPT or PROVIDER_TRANSPORT cannot satisfy this predicate, even in LOCAL.

Actual producer, not a synthetic mode flag: AuditScenarioCatalog.kt:89–103 limits LOCAL to native arithmetic original/commuted variants, with zero model requests budget. AuditLocalArithmetic.kt:19–45 creates real trace, native arithmetic, ActionGate check, actual TraceRuntime.dispatch and native execution. :46–64 finishes the trace and returns the actual row as Evidence, including independent goal and event-derived checks. AuditSuiteRunner.kt:33–43,62–77 collects actual completed observed trials; HealthDialog.kt:236–243 passes the real run.trials/end/meta/mode to report. TurnTrace.kt:64–93 emits completeness, event_count and actual recorded event kinds. Thus the report is grounded in the in-memory recorded execution trace, not logcat timing, a hardcoded zero counter or an independent packet capture. Scope limited to this native LOCAL runner and the integrity of its recorded trace; not a universal guarantee about all app network activity.

Exact-head JVM XML PASS:
- AuditScenarioReportTest.offlineClaimRequiresCompleteTracesWithoutModelOrProviderDispatch (:56–76): clean actual local evidence shows wording in both outputs; empty list suppresses it; injected MODEL_ATTEMPT and PROVIDER_TRANSPORT suppress it in both outputs; incomplete trace suppresses executive claim.
- AuditSuiteRunnerTest.localModeRunsOnlyNativeArithmeticWithNoModelOrFixtureTransport (:15–33): real LOCAL suite COMPLETED, only declared variants, zero model rounds, exactly one TOOL_ATTEMPT per observed trial.
- Android HealthReportAcceptanceTest.localSelfCheckCanBeSelectedAndCopiesOnlyLocalCoverage :231–237 asserts actual exported LOCAL report, measured denominator, 1/9 scenarios, exact offline wording, no FIXTURE_OBSERVED; PASS in both original XML files.

G8 CLOSED | execution_trace_derived=true | label_only=false | empty_or_remote_trace_suppressed=true | Android_LOCAL_34=PASS | Android_LOCAL_35=PASS | sha=fc9f8786558e992f42368983c20d414a69e7bd2c | JVM_run=49317151352 job=151750174391 | Android_run=49319438969

## Gate 9 — PASS: exact failure-set diff, no new failures

Current jobs: API34 151758272878, API35 151758272614. Reference run 49111025767 jobs API34 151070576861, API35 151070577133. GPT independently compared actual failure/error testcase name sets from current and reference XML archives. API34 added={} removed={}; API35 added={} removed={}. Both current sets identical to each other. Full class names under org.ecangi.agent.e2e:
- C4GovernanceDeviceTest.onlyTheOwnersExactPayloadIsSavedSilently
- DocumentsAndroidTest.readsEagleAuthoredArabicPdfByItsLeafAndActualCreatedPath
- EagleVisualHomeAcceptanceTest.opensOnNavyWorkspaceWithRealVoiceAndPhotoEntryPoints
- LiveWorkspaceAcceptanceTest.existingFileIsNotOverwrittenOrReportedAsSuccess
- LiveWorkspaceAcceptanceTest.refusingTheApprovalDoesNotCreateAFileOrShowVerified
- LiveWorkspaceAcceptanceTest.pendingApprovalDismissesTheQuestionLadderBeforeAnySecondWrite
- LiveWorkspaceAcceptanceTest.newApprovalClosesReadOnlyDetailsBeforeAnySecondWrite
- LiveWorkspaceAcceptanceTest.indexedSourceLabelNeverDisplaysItsSyntheticStatusOrPrivatePayload
- LiveWorkspaceAcceptanceTest.realSavedBytesAppearAsVerifiedOnlyAfterExplicitApproval
- VoiceOutputMuteAcceptanceTest.muteIsSharedBySpeechOwnersAndSurvivesActivityRecreationWithoutReplaying

Known intermittent ChatEndToEndTest.stopDuringPendingModelRequestNeverShowsLaterAnswer: PASS both APIs, XML API34 4.969 s, API35 5.802 s. Each raw evidence archive contains stop-regression/regression-observation.json with regression android.stop-late-answer, status PASS, exact candidate/run, attempt 1, respective api 34 or 35, evidence_gaps=[]; job field emulator-tests. No failure capture expected for passing test. This does not eliminate historical intermittency or close the ten baseline defects. Gate PASS is failure-set acceptance, not all-tests-green or real-device verification.

## Gate 10 / D4 — PASS: four measured suite receipts

HealthDialog.kt:229–239 captures start/actual completed count; :246–259 actual end and SDK, emits receipt in finally. AuditSuiteRunner.kt:19–23 format; :72–77 increments after completed observed trial. Exact-head JVM XML AuditSuiteRunnerTest.completedTrialCounterIncludesLastCriticalTrialAndExcludesCancelledTrial PASS. Both Android duration-reading methods PASS (gate 7).
GPT read each archived logcat.txt directly. Independent file SHA-256:
- API34 archive 16772072116 logcat.txt: b49eeae39157dc48e19c3a31e58b46e176e1739486d24165172f504cf056c12a
- API35 archive 16773677307 logcat.txt: a6d3c8e75c9f48a086e27e1b7eeed8a711f326edf693585f61d660947d784208

Exact four payloads read from raw logcat (not CI or test elapsed times):
```
selfcheck_duration suite_id=93bbe1a0-1de9-46c6-8536-1476a0549bd8 api=34 mode=LOCAL start_monotonic_ms=450259 end_monotonic_ms=450854 duration_ms=595 trial_count=62 end_state=COMPLETED
selfcheck_duration suite_id=49b0d8b1-63b2-4d16-9ea6-df8f1fd298c0 api=34 mode=FIXTURE start_monotonic_ms=432307 end_monotonic_ms=433936 duration_ms=1629 trial_count=341 end_state=COMPLETED
selfcheck_duration suite_id=92b5d3df-ed5f-41d2-b333-b6d754797296 api=35 mode=LOCAL start_monotonic_ms=463949 end_monotonic_ms=464484 duration_ms=535 trial_count=62 end_state=COMPLETED
selfcheck_duration suite_id=17b7af7d-9494-4101-b6ba-ff97fea1c5c4 api=35 mode=FIXTURE start_monotonic_ms=444981 end_monotonic_ms=446255 duration_ms=1274 trial_count=341 end_state=COMPLETED
```

Each distinct UUID occurs exactly once in its archived logcat.txt; all durations equal end minus start, all counts positive, all COMPLETED. Source test cross-checks denominator against actual report. Run 49319438969; API34 job 151758272878, API35 job 151758272614. Archive and log hashes above. Four D4 measurement receipts verified; no additional performance threshold or reliability inference.

## Gates 11–13 — NOT_TESTED (full scope only)

11 Diagnosis and retest: AuditDiagnosis.kt:24–41 and controlled synthetic tests demonstrate scoped causal checks; direct repair regression test is now PASS. Claude's accepted D3 limitation (sealed valid after-oracle INSUFFICIENT_EVIDENCE not constructible through current reviewed pipeline; after.oracle == PASS guarded and FAIL case covered) is preserved. AuditDiagnosis.kt:44–53 still explicitly reports "Intervention: NOT_TESTED" and localized mapping witness in the real report path. AuditReport.kt:125–135 exports observed arithmetic fixture localization or FLAG_ONLY/INSUFFICIENT_EVIDENCE, not a complete general incident-to-controlled intervention-to-independent RED/fix/GREEN replay record. Broader end-to-end retest, real/live causal and incident linkage acceptance evidence absent. NOT_TESTED is not rejection of D3 or already accepted synthetic components.

12 Weekly reporting / drift: AuditReport.kt:23–35 reads retained traces and evaluates R34 flag; :70–74 reports qualifying turns, excludes correction-only from incident count, explicitly prints "EVALUATOR_FAILURE: NOT_TESTED · DRIFT: NOT_TESTED". :133–135 preserves FLAG_ONLY, not sequence replay. AuditScenarioReport.kt:55 explicitly says "Drift baseline: NOT_TESTED (no approved baseline supplied)"; :75–78 distinguishes fixture value consistency from correctness. Weekly export component tests and existing reporting are not full longitudinal drift proof. No approved measured comparison baseline or independent drift evaluation with changed provider/algorithm/device conditions, so gate remains NOT_TESTED. The two downloaded emulator screenshot/logcat archives contain no standalone weekly export file; no separate export SHA-256 asserted by GPT. Even an independently verified weekly export would not close the drift gate.

13 Independent HOLDOUT: no authorized private aggregate case verdict receipt for this candidate. Public synthetic tests/fixtures and meta-seeds cannot substitute independent private acceptance. No private corpus or expected labels opened or requested; owner/Claude retain sole authority. NOT_TESTED.

## Final gate table

| Gate | Status | Evidence |
| --- | --- | --- |
| 7 | PASS | Both HealthReport suite tests PASS on both APIs; real Job.join, original assertions retained, no timeout increase. |
| 8 | CLOSED | AuditScenarioReport.kt:42–46,86–99 plus actual native producer, negative JVM test and Android LOCAL XML. |
| 9 | PASS | Reference 49111025767 exact failure-name diff 0 added/0 removed per API; Stop PASS both. |
| 10 | PASS | Four actual logcat records verified against raw archives; trial counts/clock/state corroborated by Android tests and JVM counter test. |
| 11 | NOT_TESTED | Scoped diagnosis works; complete incident intervention/retest/replay and independent broader causal receipts absent. |
| 12 | NOT_TESTED | No approved drift baseline or longitudinal comparison; report explicitly NOT_TESTED. |
| 13 | NOT_TESTED | No private aggregate acceptance receipt; no HOLDOUT access. |

Disposition: four gates satisfied within ORDER 18 scope; three remain NOT_TESTED. Engineering acceptance of known-baseline emulator failures does not make the CI run GREEN. No new final S3 acceptance/merge declared by GPT; Claude owns that decision. No production changes, CI executions or HOLDOUT access.
