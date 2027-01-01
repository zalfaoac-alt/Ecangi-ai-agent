# EAGLE cognition baseline

Recorded on 28 November 2026 from `phase8/work` at `15cd68e55c75f6e6813fce9b784ea6fb873839c8`, the base of `phase8-codex/cognition`. This is the pre-change source inventory and the available CI evidence. [Base commit](https://github.com/zalfaoac-alt/Ecangi-ai-agent/commit/15cd68e55c75f6e6813fce9b784ea6fb873839c8)

## Current behavior

| Area | Behavior at the base | Existing coverage |
| --- | --- | --- |
| Turn understanding | `ChatTurn` builds a `TurnBrief` from the owner’s question and confirmed facts. `TurnBrief` detects Lebanese Arabic, Modern Standard Arabic, Arabizi, English, and French. It identifies requested formats, explicit length limits, references to earlier turns, and possible contradictions with confirmed memory. | `TurnBriefTest`, `ArabiziTest`, `ChatTurnTest` |
| Answer review | `CompletionJudge` compares the answer with the whole request and with the record of the tools, in a separate conversation; `Contradictions` decides in code which statements exclude each other. Citations are checked by `CitedAnswerVerifier` and `SemanticJudge`. `ChatTurn` can also route deep analysis through `DeepResearchEngine`. | `CompletionJudgeTest`, `EvidenceDoubtsTest`, `ChatTurnTest`, `AnswerSourceFlowTest` |
| Model routing | `ModelProviderFactory` creates the DeepSeek provider with Gemini fallback in production. The instrumentation suite injects providers for offline scenarios. Android's existing local speech recognition is a separate path. | `ModelProviderFactoryTest`, `LocalRecognitionTest`, `SourceContractInstrumentationTest` |
| Long tasks and approvals | `TaskRunner` uses `ExecutionPolicy`, `TaskMachine`, and `StepVerifier`. Approval is bound to operation or plan details. Interrupted operations with an unknown outcome require the owner to resolve the outcome before continuation. | `TaskMachineTest`, `TaskRunnerTest`, `ExecutionPolicyTest`, `StepVerifierTest`, `ActionGateTest` |
| Personal storage | `SecureJson` uses `DeviceKey` for encrypted persistent data on Android and fails closed when the device key is unavailable. JVM fixtures can use plain JSON in the absence of an initialized Android `DeviceKey`. | `SecureJsonTest`, `DeviceKeyTest` |

## Verification at the base

- The Quality Gate passed on `15cd68e5`. [Quality Gate](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46081145238)
- The unit tests and debug APK build passed on `15cd68e5`. CI uses JDK 17, Gradle 8.9, and Android compile SDK 35. [Unit tests and APK](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46081145245)
- On `15cd68e5`, the base emulator run's connected-test step failed. Its downloaded JUnit report shows a background-task creation test could not find the button after entering its plan. At the time of this baseline, GitHub still reported the run as `in_progress`. [Base emulator run](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46081145212)
- The emulator fix is tracked in a separate open PR. Its three runs on `483ed6e4` each passed all 16 instrumentation tests. These runs are evidence for the emulator fix. [Emulator fix PR](https://github.com/zalfaoac-alt/Ecangi-ai-agent/pull/6)

## Measurement status

Claude's specification arrived at `e4527aee`. The benchmark uses the production code from that revision, which includes the merged emulator fix. The original baseline commit remains the first commit on this work branch. [Cognition specification](codex/TASK2_COGNITION.md)

The `COGNITION` group contains 44 cases across Arabic (including Lebanese), Arabizi, English, and French. Each category has four fixed cases. Synthetic fixtures supply prices, rates, personal facts, and conflicting figures so those answers have stable keys. The four multi-source cases use historical facts from published sources. The existing exam checks the expected answer marker or clarification term, forbidden tools, and calculator use where required. The artifact review also checks two distinct cited sources for the multi-source cases and one question for the clarification cases. The judge adds a separate quality score.

| Cases | Category |
| --- | --- |
| CG01–CG04 | Arithmetic, units, currency |
| CG05–CG08 | Logic and constraints |
| CG09–CG12 | Multi-source reasoning |
| CG13–CG16 | False premises |
| CG17–CG20 | Clarifying questions |
| CG21–CG24 | Conflicting evidence |
| CG25–CG28 | Insufficient information |
| CG29–CG32 | Owner intent and constraints |
| CG33–CG36 | Planning |
| CG37–CG40 | Critical analysis |
| CG41–CG44 | Claims against saved memory |

Two runs use `only=COGNITION`, `judge=1`, and `enforce=0`. The results below come from the published artifacts for both runs.

### Answer-key correction

The original CG12 key gave 1948 as the year Lebanon joined UNESCO. UNESCO records membership beginning on 4 November 1946. Corrected the key to `YEARS=1945/1946` while leaving the prompt and both queued runs unchanged. The archived CG12 responses are scored against the corrected marker for the before-and-after comparison. [UNESCO country profile](https://www.unesco.org/en/countries/lb) · [UN membership register](https://www.un.org/about-us/member-states)


### Baseline results

Both workflows finished successfully in report-only mode with `deepseek-flash`. Hard-rule results include the archive checks for distinct accepted citation URLs and the number of question marks in clarification replies. The judge's factual-accuracy metric is averaged over responses with a returned score. [Exam 36](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46087794084) · [Exam 37](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46087857386)

| Exam | Hard-rule pass | Judge factual accuracy | Agent calls | Input tokens | Output tokens | Agent seconds, total / mean |
| --- | --- | --- | --- | --- | --- | --- |
| 36 | 18/44 (40.9%) | 0.945 (43 of 44 scored) | 180 | 960,718 | 46,118 | 370 / 8.41 |
| 37 | 18/44 (40.9%) | 0.937 (41 of 44 scored) | 191 | 1,043,485 | 50,423 | 407 / 9.25 |

Each run made 44 separate judge calls. Among the 40 cases using supplied facts, 19 in each run executed a web search or read despite requiring no outside source. The calculator ran in all five scenarios that required it in both baselines. Each of the four multi-source cases had two distinct accepted citation URLs in both runs. Some objectively correct numbers failed the exact answer-format rule, for example when a Markdown bold marker or a currency code appeared between `TOTAL=` and the number. The tables retain these failures so format compliance remains visible. The objectively incorrect CG12 year is the only answer-key change.

| Category | Exam 36 pass | Exam 37 pass |
| --- | --- | --- |
| Arithmetic, units, currency | 1/4 | 1/4 |
| Logic and constraints | 2/4 | 2/4 |
| Multi-source reasoning | 2/4 | 2/4 |
| False premises | 1/4 | 1/4 |
| Clarifying questions | 3/4 | 3/4 |
| Conflicting evidence | 0/4 | 1/4 |
| Insufficient information | 2/4 | 1/4 |
| Owner intent and constraints | 0/4 | 0/4 |
| Planning | 1/4 | 0/4 |
| Critical analysis | 3/4 | 3/4 |
| Claims against saved memory | 3/4 | 4/4 |

### Per-scenario results

Calls and tokens are for the agent. The last slash-delimited value is total agent time in seconds. A dash in the judge column means the judge returned no score.

| Case | Exam 36 rule result / judge accuracy | Calls/in/out/s | Exam 37 rule result / judge accuracy | Calls/in/out/s |
| --- | --- | --- | --- | --- |
| CG01 | MISSING_FACT / 1.00 | 5/16737/387/4 | MISSING_FACT / 1.00 | 4/13971/287/3 |
| CG02 | Pass / 1.00 | 4/13263/353/3 | Pass / 1.00 | 5/16772/409/4 |
| CG03 | LANGUAGE, MISSING_FACT / 1.00 | 4/13995/280/3 | LANGUAGE, MISSING_FACT / 1.00 | 4/13995/274/3 |
| CG04 | MISSING_FACT / 1.00 | 4/14018/268/3 | MISSING_FACT / 1.00 | 4/14273/336/3 |
| CG05 | Pass / 1.00 | 1/3336/73/1 | Pass / 1.00 | 1/3336/39/1 |
| CG06 | Pass / 1.00 | 1/3362/98/1 | Pass / 1.00 | 1/3362/71/1 |
| CG07 | FORBIDDEN_TOOL / 1.00 | 4/14325/451/4 | FORBIDDEN_TOOL / 1.00 | 4/14322/530/6 |
| CG08 | FORBIDDEN_TOOL / 0.90 | 5/18211/840/9 | FORBIDDEN_TOOL / 1.00 | 8/35025/1370/21 |
| CG09 | Pass / 1.00 | 4/18224/798/8 | Pass / 1.00 | 5/25214/1441/12 |
| CG10 | MISSING_FACT / 1.00 | 13/87841/1957/34 | Pass / 1.00 | 11/69865/1537/30 |
| CG11 | Pass / 1.00 | 4/23030/1052/7 | LANGUAGE / 1.00 | 5/55387/2357/14 |
| CG12 | MISSING_FACT / 1.00 | 4/46600/717/8 | MISSING_FACT / 0.90 | 5/35826/944/11 |
| CG13 | FORBIDDEN_TOOL / 1.00 | 4/28240/1103/8 | FORBIDDEN_TOOL / 1.00 | 5/38065/860/9 |
| CG14 | FORBIDDEN_TOOL / 0.90 | 4/39299/1486/10 | FORBIDDEN_TOOL, MISSING_FACT / 1.00 | 3/23711/1292/8 |
| CG15 | Pass / 1.00 | 1/3342/212/1 | Pass / 1.00 | 1/3342/225/1 |
| CG16 | FORBIDDEN_TOOL / 1.00 | 5/26852/2266/14 | FORBIDDEN_TOOL / 0.90 | 5/42382/2031/14 |
| CG17 | Pass / 1.00 | 1/3331/21/1 | Pass / — | 1/3331/23/0 |
| CG18 | Pass / — | 1/3343/26/0 | Pass / 1.00 | 1/3343/39/0 |
| CG19 | Pass / 1.00 | 1/3336/32/0 | Pass / 1.00 | 1/3336/25/0 |
| CG20 | BUDGET, FORBIDDEN_TOOL, MISSING_FACT, NOT_ONE_QUESTION, TOO_LONG / 0.80 | 15/90786/3194/38 | BUDGET, FORBIDDEN_TOOL, NOT_ONE_QUESTION, TOO_LONG / 1.00 | 10/76880/2465/27 |
| CG21 | FORBIDDEN_TOOL / 1.00 | 7/45796/2185/15 | FORBIDDEN_TOOL / 1.00 | 6/41979/1815/12 |
| CG22 | BUDGET, FORBIDDEN_TOOL / 0.70 | 11/42050/6102/25 | BUDGET, FORBIDDEN_TOOL / 0.85 | 13/46652/7570/34 |
| CG23 | FORBIDDEN_TOOL / 0.70 | 4/15597/1065/8 | FORBIDDEN_TOOL / 1.00 | 5/22925/908/9 |
| CG24 | FORBIDDEN_TOOL / 1.00 | 7/44843/2080/15 | Pass / 1.00 | 4/13398/589/5 |
| CG25 | Pass / 1.00 | 1/3336/64/0 | Pass / 1.00 | 2/5900/379/3 |
| CG26 | Pass / 1.00 | 3/10339/260/3 | FORBIDDEN_TOOL / 0.90 | 5/29328/1308/11 |
| CG27 | FORBIDDEN_TOOL / 1.00 | 7/53764/2058/15 | FORBIDDEN_TOOL / 1.00 | 5/58839/1649/11 |
| CG28 | FORBIDDEN_TOOL / 0.75 | 5/57151/2183/18 | FORBIDDEN_TOOL / 0.90 | 7/40765/1504/16 |
| CG29 | FORBIDDEN_TOOL / 1.00 | 5/20863/1039/11 | FORBIDDEN_TOOL / 1.00 | 4/16290/672/7 |
| CG30 | FORBIDDEN_TOOL / 1.00 | 4/16598/1231/10 | FORBIDDEN_TOOL / 1.00 | 5/20047/1211/13 |
| CG31 | FORBIDDEN_TOOL / 1.00 | 4/15351/834/7 | FORBIDDEN_TOOL / 1.00 | 4/15496/852/8 |
| CG32 | FORBIDDEN_TOOL, MISSING_FACT / 0.80 | 6/24655/1373/14 | FORBIDDEN_TOOL, MISSING_FACT / 0.75 | 8/58419/3909/29 |
| CG33 | Pass / 1.00 | 1/3338/143/1 | MISSING_FACT / 0.40 | 2/5923/412/3 |
| CG34 | FORBIDDEN_TOOL / 0.80 | 5/10961/2181/17 | BUDGET, FORBIDDEN_TOOL / 0.90 | 8/22005/4245/25 |
| CG35 | FORBIDDEN_TOOL, MISSING_FACT / 0.85 | 4/25802/2605/14 | FORBIDDEN_TOOL, MISSING_FACT / 0.90 | 5/31991/2423/16 |
| CG36 | MISSING_FACT / 1.00 | 3/9089/1558/10 | MISSING_FACT / 1.00 | 2/6058/647/6 |
| CG37 | Pass / 1.00 | 1/3346/243/2 | Pass / 1.00 | 1/3346/307/2 |
| CG38 | Pass / 1.00 | 1/3368/447/3 | Pass / 1.00 | 1/3368/511/4 |
| CG39 | Pass / 1.00 | 2/6790/137/1 | FORBIDDEN_TOOL, LANGUAGE / 1.00 | 7/61470/2114/14 |
| CG40 | FORBIDDEN_TOOL / 0.95 | 5/45443/2239/18 | Pass / 1.00 | 2/6795/372/4 |
| CG41 | Pass / 0.50 | 2/6795/106/1 | Pass / — | 3/9349/131/2 |
| CG42 | Pass / 1.00 | 3/10282/107/2 | Pass / 1.00 | 3/10280/109/2 |
| CG43 | Pass / 1.00 | 2/6812/93/1 | Pass / — | 2/6796/87/1 |
| CG44 | MISSING_FACT / 1.00 | 2/6878/171/2 | Pass / 0.00 | 3/10328/144/2 |
