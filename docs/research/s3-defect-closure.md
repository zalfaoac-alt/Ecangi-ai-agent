# ORDER 16 — independent D1–D5 closure audit

Timestamp: Dec 14, 2026, 4:10 PM (Asia/Beirut; clock read at 4:10:58 PM).
Dot candidate: phase-selfcheck-s3 @ 7acd47e384203f0a2b7df73374e4f13b6be2ac63.
Canonical acceptance specification: docs/research/s3-defect-specs.md @ 5a47de18e62101db158cdaf00672fab3b2e2c996, SHA-256 62914885b6d00bf8cbd43b6d83e7bca5b404ce165181692af05bc8ec90fcfd43. Claude amendments: missing conditions UNKNOWN, never equal; actual-run duration emitted and read back, no manual measurement values. No production edits, new tests/CI, Android execution analysis, HOLDOUT access or merge. Sole write: this audit report.

## Provenance and actual receipts

- https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/9f174d47...7acd47e3 — ahead 1, behind 0; 16 changed files; no deleted files. Accepted predecessor 9f174d47886c5d866a24f2c53ac85bc757e022c4.
- https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/49301485949/job/151694670952 — exact SHA, completed SUCCESS; JVM, required JUnit evidence, lint, APK build, checksum and Quality Gate succeeded.
- JUnit artifact 16759668119: downloaded, independently hashed SHA-256 4ec930fd9dcdd215f2113251f1c6d1bfcfed713e0a27b366a4d11bfd08086b8a, exact GitHub digest match; all ZIP CRCs valid. Individual XML: 2090 total = 2089 PASS, 0 FAIL/errors, 1 existing SKIP (EagleExamTest.realAgentAgainstTheSpecification). Prior 2081 PASS + 1 SKIP; +8 PASS. APK archive 16759728022 digest cabe9edb3e687e8349a540388b7d86c5414484082fc4b679093260fdc7fc4390 and lint archive 16757489012 digest 3690cfb36a917c31cf33d87f5ab9fb98dbc0fb0128ca8bb58d7eb96c4a2a483a are GitHub metadata only, not independently downloaded.
- Source paths: main selfcheck at app/src/main/java/org/ecangi/agent/iaaa/selfcheck; corresponding JVM tests at app/src/test/java/org/ecangi/agent/iaaa/selfcheck. All new line references at target SHA; old line references explicitly labeled 9f174d47. See https://github.com/zalfaoac-alt/Ecangi-ai-agent/tree/7acd47e384203f0a2b7df73374e4f13b6be2ac63/app/src.
- CLOSED means all defect-specific requirements established in the tested scope. OPEN = concrete missing or defective specified requirement. NOT_TESTED = source/test implementation exists but required execution evidence absent. Do not equate JVM success with Android or real provider acceptance.

## D1 — CLOSED (specified synthetic recovery classifier and wrapped retry scope)

Source: TraceRuntime.kt:27–43 records and consumes the same exception by identity, with ambiguity guard per RequestAttempt; :45–63 links only an actual failed transport event. :158–174 captures the actual context and retains both spans. TurnTrace.kt:47–58,83–90,95–104 serializes request, attempt, exact failed event index and preserves span order. AuditReport.kt:167–183 keeps terminal/gate/incomplete priorities and filters duplicates for classification only; :192–209 requires exact integer earlier link and matching ordinal/attempt; :211–239 requires same known provider/model, ordered contiguous attempts, one wrapped model span per attempt, last model success and no link on final success. Transport-only historical fixture remains explicitly distinct at :225. IAAACore.kt unchanged; direct repairs not inside retry context (see b). No rules, thresholds, retry policy or original ordinal assertion changed.

Exact JUnit PASS tests:
- AuditReportTest.sameRequestRecoveryRequiresSuccessfulRetryAndDeduplicatesOnlyLinkedModelErrors (:186–246). B at :205–207; A :222; B :223; C :224–229 incl terminal EXTERNAL_FAILURE; D :230; E :231; F :232; G :233; H :234; I :235; J :236; K :237–241; L :242–245. Each isolated row class asserted, exactly one weekly incident, all event rows retained (except incomplete trace), source bytes unchanged (:215–219). Negative C retains tool_calls.requested=0 from positive fixture, but explicitly sets final error/link and fails as required. Existing unrelated retry and weekly classifier tests PASS.
- ModelTransportRetryTest.wrappedTransportRetryProducesLinkedRecoveryEvidence (:110–171). Real wrapper/context/real retry loop with fake transport; checks alternating span kinds, ordinal 1, actual attempt number, links, raw span length, retry count, exhaustion/terminal failure and independent parse error. No network. XML stdout contains actual B spans and full weekly report, exact candidate identity. Observed event sequence (index, kind, request, attempt, error, link): (0,PROVIDER_TRANSPORT,1,0,NETWORK,absent), (1,MODEL_ATTEMPT,1,0,NETWORK,0), (2,PROVIDER_TRANSPORT,1,1,absent,absent), (3,MODEL_ATTEMPT,1,1,absent,absent); last requested calls=0. Report RECOVERED_FAILURE: 1, FAILURE: 0, Weekly incidents: 1; all four raw events visible. Duration 0 ms is virtual-time fixture telemetry, not Android duration.
- ModelTransportRetryTest.onlyActualRetriesShareTheTransportRequestOrdinal (:81–103) unchanged; exact (1,0),(1,1),(2,0) assertion PASS.

Verified evidence line:
D1 PASS | same_request_recovered=RECOVERED_FAILURE | same_request_no_success=FAILURE | linked_model_duplicate=RECOVERED_FAILURE | independent_or_unlinked_error=FAILURE | raw_spans_preserved=true | real_wrapped_retry=true | run=49301485949 job=151694670952 sha=7acd47e384203f0a2b7df73374e4f13b6be2ac63 junit=16759668119/4ec930fd9dcdd215f2113251f1c6d1bfcfed713e0a27b366a4d11bfd08086b8a

Scope limit: fake provider explicitly exercises real propagation hook, not a live DeepSeek call. Additional direct-repair context proof in (b) remains NOT_TESTED. D1 closure in the specified classifier/fixture scope does not waive that independent requirement.

## D2 — CLOSED (controlled synthetic diagnosis)

AuditDiagnosis.kt:6–7 defines distinct PROVIDER_TRANSPORT and TOOL_DISPATCH boundary and factor; :17–22 mapping is one-to-one; :24–41 rejects mismatch and uses sealed, independent before-FAIL/after-PASS trials. AuditControlledTrials.kt:22–27 typed case; :45–67 requires sealed actual provider/tool event kind and relevant native tool; :135–158 records synthetic transport outcome or tool dispatch and independent projection oracle. No real provider reliability or production gate enforcement claimed.

Exact JUnit PASS: AuditDiagnosisTest.providerAndToolDispatchInterventionsCannotVerifyEachOthersBoundary (:54–69), both negative directions at :63–64, positive controls :65–66, unmapped and absent intervention :67–68. Existing wrong-factor and storage tests also PASS. The D3 residual test deficiency does not refute the separate mapping assertions, but overall causal acceptance stays blocked by D3.

D2 PASS | provider_to_tool=LOCALIZED | tool_to_provider=LOCALIZED | provider_to_provider=VERIFIED | tool_to_tool=VERIFIED | run=49301485949 job=151694670952 sha=7acd47e384203f0a2b7df73374e4f13b6be2ac63 junit=16759668119/4ec930fd9dcdd215f2113251f1c6d1bfcfed713e0a27b366a4d11bfd08086b8a

## D3 — OPEN (substantial correction verified; prior negative test not fully preserved)

AuditDiagnosis.kt:11–14 no caller boolean; :28–40 compares complete sealed snapshots across all distinct turn/audit UUIDs, both oracle verdicts, same witnessed boundary and consistent factor settings. AuditControlledTrials.kt:29–37 requires all 28 enumerated conditions non-null/equal; absent in both is not equality. :40–67 checks sealed trace identity, snapshot, setting, oracle, trace completeness, exact count/index and witness type. :71–119 records the reviewed synthetic case before dispatch (including actually initialized seed, input/oracle digests, initial state, configuration and fixture-scoped N/A); :120–179 executes typed synthetic paths and seals result. The fixed fixture constants/N/A are scoped to the reviewed harness, not evidence about real owner state/device/network. No generic real causal guarantee.

Exact JUnit PASS: AuditDiagnosisTest.conditionsAreDerivedFromRecordedTrialsAndMissingConditionsPreventVerification (:71–97). Actual seed 102 vs 101 established at :81–83; omitted condition LOCALIZED :85; two omissions explicitly unequal :86–87; recorded inequality, oracle change, absent snapshot and after-FAIL :88–93; duplicate trial :94 and before-PASS :95–96. Positive controls :75–80. AuditControlledTrialsTest.sealedFixtureEvidenceRejectsMissingSnapshotOrCondition (:13–21) PASS. Multi-factor and wrong witness negative :31–40 PASS.
Actual JUnit stdout:
- 13550271-ce4a-442e-945b-a18bbecc865d sealed=true FAIL
- 96fcf0ed-3625-4ec3-82a5-1e96fa13ab73 sealed=true PASS
- bda3ad10-1447-4443-b6f1-89c2de2c8ec5 sealed=true FAIL
- 37ab36c6-1a25-4661-8649-9c551c02d3bc sealed=true PASS
All four oracle_digest=3780cd878c3d34f53bb553a9297aa76cf7f004d442116981c32849fbc369e231. These are sealed-status/oracle receipts, not a full independently inspectable serialized condition snapshot export.

Blocking regression-test gap: old AuditDiagnosisTest.kt at 9f174d47:26 specifically required LOCALIZED when afterOracle=INSUFFICIENT_EVIDENCE with otherwise matching complete conditions. New :38–39 tests missing snapshot, :92 tests after FAIL, neither isolates an actually recorded INSUFFICIENT_EVIDENCE oracle while evidence and other conditions remain valid. AuditDiagnosis.kt:37 correctly requires PASS, so no source defect in this predicate established, but the distinct prior negative assertion was lost and no equal-or-stronger direct test of that verdict was found. The current reviewed harness yields binary PASS/FAIL on its normal paths, not that oracle result. Spec D3 explicitly preserves every prior negative assertion and tests after-not-PASS. Need a reviewed synthetic oracle-evidence gap path, with conditions otherwise equal/sealed, and actual INSUFFICIENT_EVIDENCE; assert LOCALIZED. Do not fabricate an externally supplied verdict or weaken the recorder. Report full content-free condition snapshot receipts for four real synthetic traces if Claude requires independent reinspection; existing stdout confirms sealing and oracle digest but not each condition's actual value.

Evidence line (partial; cannot issue D3 PASS):
D3 OPEN | recorded_equal_controls=VERIFIED | missing_changed_seed=LOCALIZED | both_missing=LOCALIZED | recorded_seed_mismatch=LOCALIZED | copied_pair=LOCALIZED | caller_boolean_authority=false | prior_after_INSUFFICIENT_EVIDENCE_test=NOT_TESTED | run=49301485949 job=151694670952 sha=7acd47e384203f0a2b7df73374e4f13b6be2ac63 junit=16759668119/4ec930fd9dcdd215f2113251f1c6d1bfcfed713e0a27b366a4d11bfd08086b8a

## D4 — NOT_TESTED (implementation and JVM counter verified; actual Android receipts absent)

AuditSuiteRunner.kt:19–23 exact receipt format including id, actual API field, mode, start/end, duration, count and end state; :25–31 preserves default production executor and adds completion callback; :72–77 increments immediately on append before critical return. HealthDialog.kt:229–239 obtains unique id/start monotonic time and count from actual run; :246–259 finalizes state and emits actual SystemClock.elapsedRealtime and Build.VERSION.SDK_INT in finally. Cancel before launched body is not a started execution, no fake completion. No timeout or sleep change.
Exact JUnit PASS: AuditSuiteRunnerTest.completedTrialCounterIncludesLastCriticalTrialAndExcludesCancelledTrial (:67–105): actual normal counts, critical injected test seam, cancellation after one observation, stopped/incomplete serialization; fixed numbers :100–102 only unit-test format inputs, not runtime measurements.
Exact Android tests implemented, NOT_TESTED on this run: HealthReportAcceptanceTest.selfCheckRunsSyntheticFixturesAndCopiesTheActualPartialCoverage (:176–206), localSelfCheckCanBeSelectedAndCopiesOnlyLocalCoverage (:207–240). :245–261 reads actual process logcat by unique id and requires exactly one real receipt, correct API/mode, COMPLETED, monotonic bounds, elapsed arithmetic and positive count. :197,234 cross-check actual report denominator; :264–268 real Job.join remains.
No Android analysis/run in this order; no actual four measurements, no D4 PASS line or fabricated values. Required D4 line format unchanged from spec; closure only with four real API34/35 LOCAL/FIXTURE receipts, matching JUnit/log hashes.

## D5 — CLOSED

AuditReport.kt:16–19 exact sentence, typed EvidenceScope; :38–40 fixture entry, :76 before executive counts, :93–94 immediately after Rules and evidence; weekly read :23–35 leaves UNSPECIFIED. AuditScenarioReport.kt:33–36 passes deterministic scope for observed LOCAL/FIXTURE only; original scope and drift statements retained :50–55 and fixture consistency block. No changes to AuditDecision, AuditRuleRegistry, AuditStatistics or trial-plan denominators in compare.
Exact JUnit PASS: AuditScenarioReportTest.deterministicScopeStatementPrecedesRuleResultsWithoutChangingVerdicts (:102–130), real LOCAL and FIXTURE both, one exact sentence in executive/two in technical, exact ordering, counts and unchanged verdict snapshots. AuditReportTest.weeklyReportDoesNotClaimFixtureReliabilityScope (:150–164), actual retained normal owner-purpose row, no sentence, FLAG_ONLY maintained. Other report tests PASS.
D5 PASS | exact_scope_sentence=true | before_rule_results=true | before_executive_counts=true | verdicts_unchanged=true | weekly_not_mislabeled=true | run=49301485949 job=151694670952 sha=7acd47e384203f0a2b7df73374e4f13b6be2ac63 junit=16759668119/4ec930fd9dcdd215f2113251f1c6d1bfcfed713e0a27b366a4d11bfd08086b8a

## (a) — CLOSED, source diff minimal

Read both full DeepSeekNativeProvider.kt blobs at 9f174d47 and target. Programmatically stripped only the new try/catch wrapper and its four-space indentation; resulting full source string is byte-for-byte equal to predecessor. At target :134–171 the only semantic addition is catch(IOException), traceTransport?.propagated(e), throw e; no changed request construction, endpoint, credentials, body parsing, model selection, fallback, cancellation handler, HTTP options or spend limits. RequestAttempt provenance is needed for D1 item 2 and no production behavior change identified beyond intended telemetry. :124–134 and :166–170 evidence; TraceRuntime.kt:51–59 registers only when failure event exists, so a success followed by parse error does not create a causal link. Original DeepSeekNativeProviderTest 11/11 PASS in XML, including cancellation, fallback, unmetered audit rejection, normal/truncated responses. This is source-equivalence and existing regression evidence, not live transport proof.

## (b) — NOT_TESTED (source isolation confirmed; exact direct-repair test absent)

IAAACore.kt unchanged, :114 enters ModelTransportRetry.complete. :126 truncation repair and :177 verification repair call provider.complete directly after initial retry call returns; :175 explicitly no transport retry. ModelTransportRetry.kt:32–41 scopes RequestAttempt only to withContext for one provider invocation; context exits before return to core. TraceRuntime.kt:62–63,163–172 read active context only, no global last-request fallback. Thus in ordinary traced core entry neither direct repair inherits the previous ordinal; if an outer caller supplied its own RequestAttempt, that is a different context precondition, not the normal core route.

Existing PASS tests, insufficient for requested explicit evidence:
- AuditFixtureFaultsTest.truncationAndMalformedEnvelopeEachRequireAnActualRepairCall (:61–70) checks 2 spans, 0 retries, correct answer, no leaked text, not absence of request/attempt/link. Malformed envelope path may use structural correction, not legacy verification call at :177.
- IAAACoreTest.truncatedResponseRequestsOneConciseCorrectionWithEvidenceRulesIntact (:362–376) and truncationDuringNormalJsonCorrectionAlsoDisplaysSpecificReason (:390–398) execute respective repair paths, assert count/text, not actual trace ordinals.
- ModelTransportRetryTest.onlyActualRetriesShareTheTransportRequestOrdinal (:81–103) tests two wrapped requests, not direct repairs; wrappedTransportRetryProducesLinkedRecoveryEvidence (:110–171) tests retry only.

No explicit test found in changed tests and inspected IAAACore/EnvelopeReplyGuard/AuditFixtureFaults/TraceRuntime tests that observes RequestAttempt absent at both repair sites. Proposed minimal additional test (Claude approval): IAAACoreTest.directTruncationAndVerificationRepairsDoNotInheritRequestAttempt: real core with traced synthetic provider (one test with both distinct paths); initial call has ordinal/attempt, direct repair callback has current RequestAttempt absent, its real model/transport spans omit ordinal/attempt/link, retry.count unchanged, no recovery from unrelated repair. Source claim supported, test proof missing; do not silently mark PASS.

## (c) — OPEN: assertion regression inventory

Compared exact GitHub patches for both files; old lines at 9f174d47, new lines at 7acd47e3. No old test method deleted. All AuditDiagnosisTest methods in actual XML PASS; Android source assertions only.

| Old AuditDiagnosisTest assertion/case | Replacement at target | Equivalence |
| --- | --- | --- |
| :17–19 matching operation + two pair labels -> VERIFIED | :18–20,27–28 actual two disjoint before/after pairs; :75–80 four sealed IDs | STRONGER |
| :24 multi-factor -> LOCALIZED | :34–35 same factors and actual pairs | STRONGER |
| :25 sameConditions=false -> LOCALIZED | :81–93 actual omitted/unequal seed and snapshot | STRONGER |
| :26 afterOracle=INSUFFICIENT_EVIDENCE -> LOCALIZED | :38–39 missing snapshot; :92–93 after FAIL; no explicit actual after INSUFFICIENT_EVIDENCE | NOT EQUIVALENT TEST; OPEN |
| :27–28 repeated pair -> LOCALIZED | :36 exact duplicate and :94 copied pair with different label | STRONGER |
| :33–35 PROVIDER mismatched -> LOCALIZED | :44–45 same factor plus :64 specific TOOL_DISPATCH | STRONGER |
| :33–35 STORAGE mismatched -> LOCALIZED | :44–45 same factor | STRONGER |
| :33–35 INPUT_STATE mismatched -> LOCALIZED | :44–45 same factor and :67 unmapped | STRONGER |
| :33–35 LIFECYCLE mismatched -> LOCALIZED | :44–45 same factor | STRONGER |
| :37–40 matching STORAGE -> VERIFIED | :47–51 two actual file-state pairs | STRONGER |
| :43–45 no witness + candidate -> HYPOTHESIS; no candidate -> INSUFFICIENT_EVIDENCE | :99–102 both unchanged | EQUAL |

HealthReportAcceptanceTest: no original assertTrue/assertFalse/assertExists/assertTextContains removed. Enumerate preservation, including changed setup/completion:
- FIXTURE: old :181–187 AtomicReference<Job> callback and await -> new :181–189 Job+unique UUID, actual await and log read; same Start click. Old :188 finished tag -> :190 unchanged.
- Old :194 FIXTURE suite marker -> :196; :195 8/9 scenarios -> :198; :196 no synthetic fixture text -> :199; :197 no Cedar District -> :200; :198 no Synthetic file -> :201. Each original assertion equal; :197 adds denominator comparison. Original clipboard access and Stop restoration retained.
- LOCAL: old :209–219 capture/mode/start/await -> :212–224 same path plus id/read. Old :220 finished tag -> :225; :221–222 localized prefix check -> :226–227. Old :228 LOCAL suite -> :233; :229 1/9 scenarios -> :235; :230 no model/provider used -> :236; :231 no FIXTURE_OBSERVED -> :237. Each equal; :234 adds denominator check. Clipboard and Stop restoration retained.
- Old :236–239 requireNotNull Job, run.join, waitForIdle -> :264–268 same non-null requirement and completion wait plus return id; no weaker wait. New :245–261 additional uniqueness/API/mode/state/timing/count assertions. Source regression review PASS for this file; Android execution NOT_TESTED, not inferred from JVM success.

## Final disposition

| Item | Status | Reason |
| --- | --- | --- |
| D1 | CLOSED | Exact named tests PASS, actual wrapped synthetic trace/report verified. |
| D2 | CLOSED | Both boundary mismatches and both valid controls PASS. |
| D3 | OPEN | Actual conditions/unknown guards pass, but old isolated after-INSUFFICIENT_EVIDENCE regression assertion missing. |
| D4 | NOT_TESTED | Implementation and counter PASS; four real Android duration receipts still required. |
| D5 | CLOSED | Exact sentence/placement/scope and verdict preservation PASS. |
| (a) | CLOSED | Full normalized source comparison exact; 11 existing provider tests PASS. |
| (b) | NOT_TESTED | Direct-repair source isolation confirmed; explicit test proof absent. |
| (c) | OPEN | Diagnosis one prior negative case not preserved; HealthReport assertions all retained. |

S3 not accepted. Do not close D3 or waive (b)/(c) based on aggregate green CI. D4 remains a separate authorized Android evidence gate. No further build progress or merge. No new CI initiated. Specification unchanged; proposed additional test name in (b) and targeted D3 test requirement are submitted for Claude approval.
