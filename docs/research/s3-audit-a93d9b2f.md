# ORDER 12 / Lane 1 — S3 correction re-audit

Order/evidence date: Dec 14, 2026, 2:35 PM (Asia/Beirut; order timestamp).
Target head observed on GitHub: phase-selfcheck-s3 @ a93d9b2f337e732a34d3d6dd499a9c10e77606ef.
Prior audit: docs/research/s3-audit-b32c6131.md at ecfb7895. Corrected head visible; NOT WAITING.
Scope: read-only source and existing CI evidence. No test dispatch, production edits, HOLDOUT access or merge.

## Provenance and evidence

- https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/b32c6131...a93d9b2f — ahead 2, behind 0; five changed files (two production, three test; two files added); no deletions of files.
- https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/206720d1...a93d9b2f — ahead 6, behind 0; 14 changed files, no removed files. AuditRuleRegistry, AuditDecision, AuditMetaEvaluation, accepted statistics, Android UI synchronization and existing spend/Stop rules unchanged from accepted S2.
- Minimal APK https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/49282483706/job/151628599502: SUCCESS, completed Dec 14, 2:13 PM Beirut. Unit, complete JUnit evidence, lint, APK build/checksum, Quality Gate all SUCCESS. Log line 356: 2080 passed, 1 skipped, 0 failed, 0 errors. Line 547 APK SHA-256 961299b3b8c53d290d2fa6c525c63ac3c7aaa89883b8672824b64a6933464dfd (reported by CI, APK bytes not independently downloaded).
- Quality Gate https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/49282483602/job/151628599132: SUCCESS, completed 2:07 PM Beirut; line 179 static @Test count 2080. Static count is not executed count.
- JUnit artifact 16749092003: locally downloaded, all ZIP CRCs OK, independently computed SHA-256 212f11d9dd9270010dc162ee2342dee9267e74880fdf2dc211fa38d8f35e07c7 matches GitHub. Parsed individual XML: 2081 total, 2080 PASS, 1 SKIP (unchanged EagleExamTest.realAgentAgainstTheSpecification), 0 FAIL. Prior b32c6131 total 2078, 2076 PASS, 1 FAIL, 1 SKIP. Accepted S2 total 2072, 2071 PASS, 1 SKIP (run 49263338510); no test count regression.
- APK archive 16749466785 GitHub digest sha256:75fd2684c795040909833166e85e1d666ebbae6c62a639873ec09ba0d7f3086f; lint archive 16750195405 digest sha256:8ec2a261940e452bde48de8dbac91eac59899a1ac7d744c3784e4b4f69222062. Metadata only; no independent archive readback for these two.
- Exact-head run enumeration returned these two completed runs only. No Android acceptance on this SHA, no real-device/paid LIVE/HOLDOUT evidence. No S3 final acceptance claimed.

## Correction audit

1. PASS — AuditFixtureConsistency.kt:7–13 defines SAME_EXACT_VALUE / DIFFERENT_VALUES / INSUFFICIENT_EVIDENCE; compares exact BigInteger observations only, missing/one value insufficient. Lines 15–31 restrict input to reviewed arithmetic fixture with complete audit trace, successful native arithmetic receipt, R21 PASS and original operand set. R22 goal is deliberately not inferred from equal values. No model or provider invoked by comparison.
2. PASS — AuditScenarioReport.kt:31–39 derives counts and verdicts before rendering; 73–78 appends comparison in its own separated paragraph in FIXTURE mode only. Line 75 exact required wording: "Fixture value comparison: consistency across runs is not correctness." SAME_EXACT_VALUE line itself has no pass/fail word; no signal in executive report, no alteration to verdicts, statistical denominators or rule predicates. Drift remains NOT_TESTED at line 53.
3. PASS — AuditFixtureConsistencyTest.kt:8–14 renamed compareClassifiesExactFixtureValuesOnly; exact same/different, missing and singleton assertions retained. AuditScenarioReportTest.kt:78–85 checks report and no false baseline improvement; 87–100 snapshots every scenario verdict and each rule-number/check verdict from same trials, renders once, compares before/after unchanged, checks disclaimer, no pass/fail wording on signal line, no signal in executive. All three named tests PASS in original XML. Limitation: invariance test uses two correct equal-value fixture observations, not mixed FAIL/INSUFFICIENT fixtures. Source path is presentation-only; adding negative-case invariance could strengthen evidence but is not an extra acceptance threshold imposed here.
4. PASS — original failure corrected: ModelTransportRetryTest.kt:86 uses qualified kotlin.coroutines.coroutineContext, preserving checkNotNull and exact expected assertion at 102: listOf(1L to 0, 1L to 1, 2L to 0). Lines 93–101 still exercise complete -> context -> real trace serialization. onlyActualRetriesShareTheTransportRequestOrdinal PASS in JUnit; previous failure was context shadowing, not a measured ordinal mismatch. Production code unchanged since b32c6131: ModelTransportRetry.kt:32–50; TraceRuntime.kt:27–41; TurnTrace.kt:26–28,51–55,81–87. Test proves actual fixture transport association, not real provider reliability.

## 13-gate re-evaluation

All source references refer to a93d9b2f. Main selfcheck paths under app/src/main/java/org/ecangi/agent/iaaa/selfcheck; tests under corresponding app/src/test/java. Links: https://github.com/zalfaoac-alt/Ecangi-ai-agent/tree/a93d9b2f337e732a34d3d6dd499a9c10e77606ef/app/src. PASS for gates 1 and 6 is the current authorized JVM/build and structural scope, not a claim that Android, live or private acceptance ran; these are separately NOT_TESTED below.

| Gate | Verdict | Evidence |
| --- | --- | --- |
| 1 Provenance/scope | PASS | Compare above, no deleted files; ModelTransportRetryTest.kt:81–102 corrected without assertion relaxation; AuditFixtureConsistency.kt:6–32 / AuditFixtureConsistencyTest.kt:8–14 matched; run 49282483706 job 151628599502 and quality run 49282483602 job 151628599132 all mandatory JVM/lint/APK/quality steps PASS. Android and other applicable runtime receipts remain pending separately. |
| 2 Rules/oracles | PASS | AuditRuleRegistry.kt:79–113,216–218; AuditDecision.kt:10–28,52–66 unchanged; XML AuditRuleRegistryTest 6/6, AuditExecutorTest 6/6; AuditScenarioReportTest.kt:87–100 verifies comparison does not modify verdicts. |
| 3 S1 isolation/trace | PASS | TurnTrace.kt:9–21,64–87; TraceRuntime.kt:78–110; TurnTraceStore.kt:30–57,68–91 unchanged from prior audit; XML TurnTraceTest 2/2, TurnTraceStoreTest 7/7, TraceRuntimeTest 3/3, SelfCheckBoundaryTest 4/4, DiagnosticsTest 4/4, AuditExecutorTest 6/6. Structural/fixture evidence only. |
| 4 Seeded mutants | PASS | AuditMetaEvaluation.kt:88–106,107–116 and AuditMetaEvaluationTest.kt:9–39 unchanged; XML 2/2; 14/14 critical, 3 controls, zero false FAIL, confusion(18,3,0,0,2). 12 rule critical flags AuditRuleRegistry.kt:216–218 unchanged. Public seeds only. |
| 5 Scenario/statistics | PASS | AuditScenarioCatalog.kt:43–45,89–122; AuditSuiteRunner.kt:24–34,39–73; AuditScenarioReport.kt:61–77 computes original metrics, then displays comparison separately; XML AuditScenarioReportTest 7/7, AuditFixtureConsistencyTest 1/1, AuditStatisticsTest 4/4, AuditSuiteRunnerTest 4/4, AuditCoverageRegistryTest 2/2, AuditCalibrationTest 2/2. No drift or device inference. |
| 6 Fault/retry/Stop/spend | PASS | ModelTransportRetryTest.kt:86,93–102 corrected and actual assertion passes; ModelTransportRetry.kt:30–50; TraceRuntime.kt:27–41; TurnTrace.kt:81–87. XML ModelTransportRetryTest 7/7, AuditFixtureFaultsTest 5/5, AuditRetryContractTest 5/5, SpendInterceptorTest 7/7, AuditRunPolicyTest 2/2, AuditSpendLedgerTest 3/3, AuditPaidCallsTest 3/3. Paid/live/device receipts not inferred. |
| 7 Android sync/no timeout | NOT_TESTED | HealthReportAcceptanceTest.kt:176–188,204–230,236–239; HealthDialog.kt:233–258 real Job join unchanged, no timeout increase in compare. No exact-head Android run. |
| 8 Offline claim | NOT_TESTED | AuditScenarioReport.kt:40–50,84–98 unchanged logic, JVM AuditScenarioReportTest.kt:56–75 and AuditSuiteRunnerTest local mode PASS; both required Android HealthReport receipts absent. |
| 9 Android failure-set | NOT_TESTED | HealthReportAcceptanceTest.kt:176–234 unchanged; run 49255397394 is S2 only; no new failure-set comparison or Stop evidence. |
| 10 Durations | NOT_TESTED | HealthDialog.kt:250–252 records monotonic elapsedRealtime; no exact-head four per-mode/per-API measurements, trials or end receipt. |
| 11 Diagnosis/retest | NOT_TESTED | AuditDiagnosis.kt:17–35, AuditReport.kt:105–119; AuditDiagnosisTest 3/3, AuditReportTest 7/7 PASS. For general S3 diagnosis, verified interventions/retest receipts remain incomplete; the specific retry regression does have RED -> fix -> GREEN. |
| 12 Weekly/drift | NOT_TESTED | AuditReport.kt:18–30,47–74,146–188; TurnTraceStore.kt:43–57,94–110; AuditReportTest 7/7 PASS. AuditScenarioReport.kt:53 explicitly no approved drift baseline, 75–76 comparison not correctness. No complete drift/latency/memory/device evidence. |
| 13 Private acceptance | NOT_TESTED | AuditMetaEvaluation.kt:33; AuditScenarioReportTest.kt:47–54; no authorized private aggregate receipt, no corpus access. |

Tally: 6 PASS, 0 FAIL, 7 NOT_TESTED under stated scope. Gate 1/6 prior FAIL closed by exact-head evidence, not by weakening requirements. No new acceptance thresholds.

## Changed test evidence

Delta since b32c6131: ModelTransportRetryTest 7/7, AuditFixtureConsistencyTest 1/1, AuditScenarioReportTest 7/7. Individual relevant names verified from XML:
- onlyActualRetriesShareTheTransportRequestOrdinal — PASS.
- compareClassifiesExactFixtureValuesOnly — PASS.
- fixtureReportShowsConsistencyWithoutPromotingItToOutcomeOrBaselineEvidence — PASS.
- renderingFixtureValueComparisonLeavesAllCheckAndScenarioVerdictsUnchanged — PASS.
- All remaining six ModelTransportRetryTest and five existing AuditScenarioReportTest methods PASS.
All other earlier changed classes remain PASS: AuditDiagnosisTest 3/3, AuditReportTest 7/7, TraceRuntimeTest 3/3. No new skips.

Recommendation: ACCEPT the narrowly scoped corrections and JVM/minimal APK gates; Claude may order Android acceptance on this exact SHA. S3 overall remains IN PROGRESS; no final acceptance or merge. No test runs initiated by GPT.
