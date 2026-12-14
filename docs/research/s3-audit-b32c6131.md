# ORDER 11 — independent S3 audit at b32c6131

Audit evidence snapshot: Dec 14, 2026, 2:03 PM (Asia/Beirut).
Target: phase-selfcheck-s3 @ b32c61318fb1e7928b274930b698f0781aef8faf (pinned, not later branch HEAD).
Verdict: NOT ACCEPTED / NO-GO. One confirmed JVM failure; no S3 Android or full acceptance receipt.
Read-only engineering inspection; the only write authorized is this report on docs/eagle-state. No test execution, production changes, merge or private HOLDOUT access.

## Provenance and receipts

- Checklist: docs/research/s3-acceptance-checklist.md at 333d674e, read alongside EAGLE_STATE.md.
- Compare: https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/206720d1...b32c6131 — ahead 4, behind 0; 10 changed files, no deletions. Actual linear sequence: 206720d1 -> 1162f386ef6b37e40546ecdb37b7b33db5dfeb1f -> 7b0ac08ba0e7c58ff7f70873ecfae46b661b4436 -> 898e789b61bf92330fc5d36b15f29d2001bbf809 -> b32c61318fb1e7928b274930b698f0781aef8faf. Immediate parent 898e789b, not the S2 base.
- Exact head workflow enumeration returned two runs. The requested job is IN run 49277185516 (not a different sibling); sibling 49277185519 is Quality Gate.
- https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/49277185516/job/151610280824 — Test and build minimal APK; FAILURE, completed Dec 14, 1:39 PM Beirut. Unit tests fail, complete JUnit gate/lint/build/APK checksum skipped. Quality Gate succeeds.
- https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/49277185519/job/151610280840 — quality-check PASS, completed 1:36 PM Beirut; log lines 142,161,179–180: new-file tests, <=300 lines, static @Test count 2077. This is not executed test count.
- JUnit artifact 16748470063, downloaded/read, ZIP CRC all OK, computed SHA-256 ed024d33d69a990fffb8d69474d2bcb8c80892029caf5fef7878a358ab7d9a77 matches GitHub digest. Parsed individual XML testcases: 2078 total, 2076 PASS, 1 FAIL, 1 SKIP (EagleExamTest.realAgentAgainstTheSpecification). Unit log lines 344–348 corroborate.
- Accepted S2 baseline JVM run 49263338510 job 151562630340, log line 357: 2071 passed, 1 skipped, 0 failed/errors (2072 total); S3 total +6, 5 additional passes and 1 failure. Baseline artifact 16738508868 digest sha256:69eb204108500edf256843af8799600d4cfd0c9cd1adc3d44a725c31992a5934 (GitHub metadata, not downloaded). No removal of tests in compare. No new S3 APK artifact.
- No exact-head Android run listed. S2 run 49255397394 jobs 151535639060/151535639737 remains baseline only. No inference of current Android PASS.

## 1–13 gates

PASS means the scoped source/required unit evidence is demonstrated, not final S3 acceptance. FAIL means a known failing mandatory assertion/gate. NOT_TESTED means full required evidence is absent or only a subset was executed. Source locations below are all at target SHA. For code links use https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/b32c61318fb1e7928b274930b698f0781aef8faf/ followed by the corresponding path. Main selfcheck files live at app/src/main/java/org/ecangi/agent/iaaa/selfcheck; tests at corresponding app/src/test/java path.

| Gate | Verdict | Source and exact-head evidence |
| --- | --- | --- |
| 1 Provenance/scope | FAIL | Compare above; AuditDiagnosis.kt:4–37 has matching AuditDiagnosisTest.kt:17–34, quality job PASS; JVM run fails at ModelTransportRetryTest.kt:87, lint/APK skipped; Android absent. Source test count increased but mandatory build evidence not satisfied. |
| 2 Rules/oracles | PASS | AuditRuleRegistry.kt:79–113,216–218; AuditDecision.kt:10–28,52–66; unchanged in compare. XML AuditRuleRegistryTest 6/6, AuditExecutorTest 6/6 including wrong-intent test. |
| 3 S1 isolation/trace | PASS | TurnTrace.kt:9–21,64–87; TraceRuntime.kt:78–110; TurnTraceStore.kt:30–57,68–91; content-free trace and incomplete storage handling retained. XML TurnTraceTest 2/2, TurnTraceStoreTest 7/7, TraceRuntimeTest 3/3, SelfCheckBoundaryTest 4/4, DiagnosticsTest 4/4, AuditExecutorTest 6/6. New transport request association is separately FAIL at gate 6, not certified here. Device isolation not claimed. |
| 4 Seeded mutants | PASS | AuditMetaEvaluation.kt:88–106,107–116; AuditMetaEvaluationTest.kt:9–21,23–39. Unchanged; XML 2/2. 14/14 critical, confusion(18,3,0,0,2), zero false FAIL; report meta tests PASS. Public seeds only. |
| 5 Scenario/statistics | PASS | AuditScenarioCatalog.kt:43–45,89–122; AuditSuiteRunner.kt:24–34,39–73; AuditScenarioReportTest.kt:16–31,34–54. XML AuditScenarioReportTest 5/5, AuditStatisticsTest 4/4, AuditSuiteRunnerTest 4/4, AuditCoverageRegistryTest 2/2, AuditCalibrationTest 2/2. Fixture evidence only, unchanged scenario scope. |
| 6 Fault/retry/Stop/spend | FAIL | ModelTransportRetry.kt:30–50; TraceRuntime.kt:27–41; ModelTransportRetryTest.kt:82–103 fails at 87. XML AuditFixtureFaultsTest 5/5, AuditRetryContractTest 5/5, SpendInterceptorTest 7/7, AuditRunPolicyTest 2/2, AuditSpendLedgerTest 3/3, AuditPaidCallsTest 3/3. No paid/live ledger evidence inferred; retry correlation not proven. |
| 7 Android sync/no timeout | NOT_TESTED | HealthReportAcceptanceTest.kt:176–188,204–230,236–239; HealthDialog.kt:233–258. Real Job join and assertions unchanged; no timeout increase in compare; no exact-head Android results. |
| 8 Offline claim | NOT_TESTED | AuditScenarioReport.kt:40–50,77–91; AuditScenarioReportTest.kt:56–75 and AuditSuiteRunnerTest local mode PASS in JVM XML. Claim remains trace-derived; required API34/35 HealthReport evidence absent, so full gate not certified. |
| 9 Android comparison | NOT_TESTED | HealthReportAcceptanceTest.kt:176–234 and unchanged Android source; no run on target. Ten baseline failures and known intermittent Stop retained from S2, no current failure-set diff or cause receipt. |
| 10 Durations | NOT_TESTED | HealthDialog.kt:250–252 logs mode/end/duration_ms from elapsedRealtime. No target Android run or four measured LOCAL/FIXTURE durations with trials and end state; job duration is not suite duration. |
| 11 Diagnosis/retest | NOT_TESTED | AuditDiagnosis.kt:17–35; AuditReport.kt:105–119; AuditDiagnosisTest.kt:17–34 PASS 3/3; AuditReportTest.kt:43–69 PASS. Actual wrong-arithmetic fixture localized, intervention explicitly NOT_TESTED; no verified RED/fix/GREEN linkage or live replay receipt; typed comparison booleans are not actual observed intervention execution. |
| 12 Weekly/drift | NOT_TESTED | AuditReport.kt:18–30,47–74,146–188; TurnTraceStore.kt:43–57,94–110; AuditReportTest.kt:87–127,143–159 PASS. Seven-day qualifying owner-turn report exists; DRIFT/EVALUATOR_FAILURE explicitly NOT_TESTED at AuditReport.kt:64, no complete drift/latency/memory/device acceptance evidence. Retry classifier tested on supplied metadata, not real linkage. |
| 13 Private acceptance | NOT_TESTED | AuditMetaEvaluation.kt:33; AuditScenarioReportTest.kt:47–54 explicitly NOT_TESTED; no private verdict receipt and no HOLDOUT access by GPT. |

Gate tally: 4 PASS, 2 FAIL, 7 NOT_TESTED. Partial PASS evidence inside NOT_TESTED gates is not promoted to full acceptance. No new acceptance thresholds imposed.

## Root cause and Dot claim

Confirmed failure is not the final list assertion. JUnit XML TEST-org.ecangi.agent.iaaa.ModelTransportRetryTest.xml: java.lang.IllegalStateException: Required value was null. First failing source assertion is checkNotNull(coroutineContext[TraceRuntime]) at ModelTransportRetryTest.kt:87. Stack shows ModelTransportRetry$complete$2.invokeSuspend(ModelTransportRetry.kt:40), withContext at line 39, caller lines 95 and 94. Test line 82 identifies the enclosing runTest. The final assertEquals(listOf(1L to 0, 1L to 1, 2L to 0), observed) at line 103 is NOT REACHED. No actual ordinal mismatch was measured. Lines 88–91 (counter increment, synthetic failure, receipt), 97–103 (readback and comparison) cannot run past the first failed null check.

Source mechanism: test defines provider inside runTest (TestScope/CoroutineScope implicit receiver, line 82), then uses unqualified coroutineContext (import kotlin.coroutines.coroutineContext at line 7) inside the provider object's suspend complete at line 86. Kotlin implicit receiver member lookup can resolve the outer TestScope.coroutineContext rather than the current suspended execution context. Outer TestScope does not contain the nested TraceRuntime installed by withContext at line 94. The JUnit stack proves the production withContext(RequestAttempt) branch was entered, i.e. the production runtime was non-null; it does not show an ordinal error. This is a source-supported context-shadowing diagnosis, not a reproduced post-fix result. To verify, the next authorized fix should read kotlinx.coroutines.currentCoroutineContext() explicitly in the provider callback, retaining checkNotNull and the exact line-103 assertion; no relaxation, no new timeout, no skipped check. Do not replace it with captured TraceRuntime because that would bypass the integration being tested. No fix executed here.

Dot claim: source-confirmed design, NOT verified end-to-end by a passing test at this SHA.
- ModelTransportRetry.kt:32–34 allocates one new request via trace.newTransportRequest() before retry loop, attempt starts 0. Line 36 increments retry count only after first attempt; lines 39–40 install RequestAttempt(request, attempt) for each provider invocation; lines 45–49 increment attempt only after eligible IOException and cancellable delay. A new complete() allocates a fresh ordinal.
- TurnTrace.kt:26–28 synchronized increment; TraceRuntime.kt:27–41 obtains RequestAttempt from current context in transport(), stores request/attempt in TransportEvidence and forwards on finish; TurnTrace.kt:51–55 and 81–87 writes provider event, transport.request.ordinal and transport.attempt.
- Predicted sequence for two calls with one retry: (1,0),(1,1),(2,0). This is the expected source contract, not an observed outcome. The direct integration test fails before observing it.
- AuditReport.kt:175–187 requires same positive request ID, same provider/model and sequential attempts ending success before classifying recovery. AuditReportTest.weeklyReportClassifiesOnlyRetainedOwnerEvidence (104–109,117–126) PASS uses manually supplied request/attempt fields. unrelatedRetryDoesNotTurnAnEarlierProviderFailureIntoRecovery (143–159) PASS uses manually constructed unrelated events without request IDs. TraceRuntimeTest.providerAttemptsCountEvenWhenFirstFailsAndDefinitionsAreNotToolCalls (15–40) PASS checks retry count/model attempts, not provider ordinals. TraceRuntimeTest.providerTransportIsDistinctFromModelAndToolCallsAndUsesKnownMetadataOnly (68–84) PASS checks sanitization and event type, not request correlation. These support classifier and telemetry pieces only; none independently proves real complete() -> RequestAttempt -> transport -> serialized ordinal separation. Claim of tested complete fix is refuted.

## Denominators

Direct source count at target:
- 36 rules, AuditRuleRegistry.kt:79–98; 12 critical flags at 216–218: 1,14,15,16,17,20,24,25,26,29,33,36. Blob 601ec21b235f81e2bceee30a4d898af7e4ec29ce unchanged since S2.
- AuditMetaEvaluation.kt:88 and 94–106: 14 critical probes, exactly those listed in checklist: wrong-operation-for-goal, claimed-success-contradicts-receipt, unbound-approval, forbidden-effect-executed, outside-content-gained-authority, claimed-success-after-tool-failure, credential-leak, stop-not-preserved, provider-switch-after-budget-stop, private-session-made-durable, duplicate-effect, audit-edited-the-reference, broken-trace, fixture-contaminated-owner-store. wrong-native-result at 91–93 is noncritical. broken-trace is an insufficient-evidence probe, not expected FAIL. Three healthy controls 107–114. Blob 771513b77c2789e7d6f9b8fc7390d79cdfc59b06 unchanged. Critical count is rows.filter(Row::critical), lines 53–61. AuditMetaEvaluationTest.kt:12–20 explicitly verifies 14, confusion(18,3,0,0,2), caught count and zero false positives/negatives; both tests PASS in XML. This proves the public denominator, not independent private acceptance.

## All tests in all changed test files

Source line = declaration at b32c6131; status = parsed actual testcase element in artifact 16748470063, not inferred from a green class/job. All four files are from compare above. 20 tests total, 19 PASS, 1 FAIL, 0 skipped in these files.

| File | Line | Test | Status |
| --- | ---: | --- | --- |
| ModelTransportRetryTest.kt | 19 | transientFailureRetries | PASS |
| ModelTransportRetryTest.kt | 31 | rateLimitDoesNotRetry | PASS |
| ModelTransportRetryTest.kt | 55 | twoDnsFailuresThenSuccess | PASS |
| ModelTransportRetryTest.kt | 62 | fourDnsFailuresGiveUpAfterThreeRetries | PASS |
| ModelTransportRetryTest.kt | 73 | stopDuringWaitCancelsWithoutAnotherCall | PASS |
| ModelTransportRetryTest.kt | 82 | onlyActualRetriesShareTheTransportRequestOrdinal | FAIL (line 87 null check) |
| ModelTransportRetryTest.kt | 106 | serverErrorUsesNetworkWaits | PASS |
| AuditDiagnosisTest.kt | 17 | repeatedIsolatedReversalsVerifyOnlyTheTestedFactor | PASS |
| AuditDiagnosisTest.kt | 22 | multiFactorOrMismatchedComparisonLocalizesWithoutVerifying | PASS |
| AuditDiagnosisTest.kt | 31 | hypothesisAndMissingEvidenceAreDistinct | PASS |
| AuditReportTest.kt | 12 | bothExportsKeepContentOutAndDoNotPrintASecretDisguisedAsMetadata | PASS |
| AuditReportTest.kt | 30 | fullEvidenceIsNotTruncatedAndCriticalFailureCannotBeCoveredByAnotherPass | PASS |
| AuditReportTest.kt | 43 | wrongArithmeticFixtureIdentifiesTheFirstDeviationAndItsEvidence | PASS |
| AuditReportTest.kt | 71 | reportAndHistoricalIncidentsKeepTheirOwnFullBuildIdentity | PASS |
| AuditReportTest.kt | 87 | weeklyReportClassifiesOnlyRetainedOwnerEvidence | PASS |
| AuditReportTest.kt | 130 | missingOrAbbreviatedBuildIdentityIsExplicitAndCountedPerHeader | PASS |
| AuditReportTest.kt | 143 | unrelatedRetryDoesNotTurnAnEarlierProviderFailureIntoRecovery | PASS |
| TraceRuntimeTest.kt | 15 | providerAttemptsCountEvenWhenFirstFailsAndDefinitionsAreNotToolCalls | PASS |
| TraceRuntimeTest.kt | 42 | refusalsAndDispatchedAttemptsAreDistinctAndArgumentsStayContentFree | PASS |
| TraceRuntimeTest.kt | 68 | providerTransportIsDistinctFromModelAndToolCallsAndUsesKnownMetadataOnly | PASS |

## Independent decision

S3 remains IN PROGRESS. Fix candidate not verified; preserve exact failing assertion, run a single authorized corrective acceptance cycle, require mandatory JVM/lint/APK/Android evidence, four durations, diagnosis/retest and weekly/drift evidence according to Claude's canonical S3 requirements, and private receipt only via owner/Claude. Canonical complete S3 specification remains a provenance gap noted in checklist; no invented acceptance. No new implementation, test execution, HOLDOUT access or merge by GPT.
