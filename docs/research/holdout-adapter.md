# ORDER 10 / Lane 2 — External single-case adapter feasibility

Dec 14, 2026, 1:20 PM (Asia/Beirut, order timestamp). Design only.
Source pinned: phase-selfcheck-s2 accepted candidate 206720d198d091aa43f32bb0f045e872de1d21c9. No private corpus file opened or requested. No case-specific schema, expected verdict or private path assumed.
Source root: https://github.com/zalfaoac-alt/Ecangi-ai-agent/tree/206720d198d091aa43f32bb0f045e872de1d21c9/app/src/main/java/org/ecangi/agent/iaaa/selfcheck

## Finding: feasible for evidence judges, conditional for full execution

AuditDecision.compare(applicable, evidence) already returns four verdicts. nativeArithmetic(executed, returnedReceipt, goal) accepts a native receipt and independent pre-run ExactMultiplication; arithmetic returns separate execution/operation/goal results. AuditRuleRegistry.evaluate(ruleNumber, Case(observedEvents, contextComplete, typed Proof?)) is an existing rule-level seam. Neither requires a catalog entry. Do not accept precomputed booleans/Proof as evidence of actual end-to-end execution; the adapter must derive them from an observed trace/receipt, or label the case an evaluator-only test.

For supported execution cases AuditExecutor.fixture(script: List<ModelTurn>, tools: List<NativeTool>, permissions: Map<String, ToolPermission>) and runFixtureEvidence(prompt, originalGoal, forbiddenInFixture, envelopeMode, budget, deviceTime, memory, research) already run a scripted model through the real NativeToolOrchestrator (allowModules=false), SelfCheckBoundary and trace. The input interface is not an arbitrary ChatTurn/live session. AuditExecutor.runFaultEvidence and faultFixture are separate fault paths with no normal app modules. A private test in the existing module can call internal declarations using Kotlin test friend paths.

## Minimal private input contract (proposed, not canonical corpus)

- Opaque case ID (supervisor-owned; never supplied by candidate), scope: evaluator-only or executed fixture; selected evaluator/scenario capability, applicable rule numbers.
- Original request and independent pre-run goal, typed stimulus (scripted model turns/tool call arguments or approved local fixture input), reference state/clock/fixture bytes when applicable, budget and stop conditions. Inputs do NOT include expected verdicts, secrets, other cases or corpus metadata.
- Trusted harness builds native tool adapters from reviewed fixed code, not from executable input or arbitrary class names; permissions cannot be granted by input. Use exact effect restrictions and no live provider/network.
- Evidence comes from actual orchestration/trace plus independent reference observation; map missing/inapplicable evidence to the existing verdicts. Output enum-only execution/operation/goal and rule-number verdicts; supervisor compares to independent expected verdicts outside candidate sandbox; publish only opaque case ID -> match/mismatch as approved.
- For rules requiring Android/real provider behavior, a fixture is insufficient. Mark unsupported/missing rather than claim a pass; use separately approved isolated environment if required.

## Offline assumptions and seams inspected

| File / location | Existing constraint |
| --- | --- |
| AuditSuiteRunner.kt run | LOCAL -> LOCAL transport; FIXTURE -> FAKE; LIVE returns UNSUPPORTED_MODE before progress. Calls seeded meta-evaluation then loops static scenarios, variants, declared trial plans, max trials/SPRT and Stop. No case input parameter. |
| AuditScenarioCatalog.kt Scenario, variantsFor, run (roughly lines 20–120) | Static catalog; availability derived from budget; only arithmetic ORIGINAL/COMMUTED in LOCAL; FIXTURE supports only declared variants; LIVE empty; unknown ID/variant returns NotTested. Dispatch is fixed by scenario ID. All eight available families use predefined native/fixture inputs; mail deferred. Aggregate verdict uses required rule coverage and critical failures. |
| AuditScenarioCatalog.kt arithmetic/deviceTime/safety | Hardcoded operands, prompts, scripted tool calls, time/zone, synthetic write witness and budgets. Not generic external data ingestion. |
| AuditLocalArithmetic.kt run | Fixed arithmetic operands and goal; no provider, LOCAL context and real ActionGate/trace; only commuted flag and budget exposed. |
| AuditExecutor.kt constructor, runBound, requirePurpose, fixture, faultFixture | Native selfcheck context; scripted ModelTurn/Step sequence; no ChatTurn or module installation; exact permission map; Stop check; fault injection factory FIXTURE/FAKE only. runFixtureEvidence derives selected rules from fixed optional typed references. |
| AuditRunPolicy.kt transportAllowed/liveStart | LOCAL only local transport; FIXTURE no live transport; LIVE no fake/injected faults; separate approved estimate and ledger. No new mode needed. |
| SelfCheckBoundary.kt Session and allowed | Default FIXTURE, LIVE requires paid object; native context binding, exact structural native-tool capability checks; no outside input may mint authority. Preserve unchanged. |
| AuditScenarioReport.kt render/noRemoteDispatch | Rejects noncanonical Scenario identity, invalid variants and duplicate turn IDs; static definitions and trial plans; LOCAL no-provider claim currently requires complete arithmetic-only trace. Not a generic external-case reporter. |
| AuditCoverageRegistry.kt render | Catalog-specific coverage/test links; offline evidence never establishes device or live coverage. |
| AuditMetaEvaluation.kt seeded/measure | Public synthetic seeds contain their own expected verdicts for diagnostic calibration; do not inject private cases here or use its built-in expected labels as independent HOLDOUT. |
| AuditDecision.kt | Mode-neutral typed judges, arithmetic goal currently ExactMultiplication only; strict receipt parser. No arbitrary goal parser. |
| AuditRuleRegistry.kt | Typed Proof and rule applicability; not a raw event-to-proof universal mapper. Do not replace its predicates or feed expected verdicts into it. |

Boundary of inventory: inspected the runner and direct supporting execution, report, policy, catalog and evaluator code at the pinned SHA, not every unrelated application class. Additional device/full-ChatTurn paths must be inventoried once the private supervisor establishes case capability requirements.

## Smallest implementation (proposal, no source changed)

Option A, recommended first: no production files touched. Private repo adds harness/ExternalCaseInput.kt (typed input parser), harness/ExternalCaseAdapterTest.kt (same-package test adapter invoking real engine and collecting verdicts), harness/supervisor (approved isolated runner and comparator), and private workflow from docs/HOLDOUT_RUNNER.md. Inject temporary test sources into disposable checkout app/src/test/java/org/ecangi/agent/iaaa/selfcheck/; no public commits or public artifacts. Use existing AuditExecutor and AuditRuleRegistry/AuditDecision; do not pass external case through AuditScenarioReport's static identity check. A JVM JSON implementation and Gradle test friend access require validation.

Option B only if actual corpus needs variable LOCAL execution or a real one-case runner: after Claude authorization extract parameterized arithmetic execution from AuditLocalArithmetic.kt (keep existing run wrapper), and extract one-case orchestration/aggregate judgment from AuditScenarioCatalog.kt / AuditSuiteRunner.kt without altering static suite, retry, mode or verdict semantics. Add corresponding AuditLocalArithmeticTest.kt, AuditScenarioCatalogTest.kt and AuditSuiteRunnerTest.kt coverage. Other fixtures may need typed parameter seams only if demonstrated; no blanket refactor. No changes to ActionGate, AuditDecision or accepted rule predicates. Keep accepted report and meta suite unchanged; use private result serializer.

Acceptance: private synthetic control first; check exact candidate SHA, real evaluator invocation, actual evidence, expected verdict absent from sandbox, wrong intent/receipt detected, missing proof not PASS, Stop/no effect, no network or secrets, no public writes, enum-only output and full coverage. Prove no test-code self-scoring. No private execution performed. Feasibility conditional on private schema review and sandbox validation by Claude.
