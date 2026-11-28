# EAGLE cognition baseline

Recorded on 28 November 2026 from `phase8/work` at `15cd68e55c75f6e6813fce9b784ea6fb873839c8`, the base of `phase8-codex/cognition`. This is the pre-change source inventory and the available CI evidence. [Base commit](https://github.com/zalfaoac-alt/Ecangi-ai-agent/commit/15cd68e55c75f6e6813fce9b784ea6fb873839c8)

## Current behavior

| Area | Behavior at the base | Existing coverage |
| --- | --- | --- |
| Turn understanding | `ChatTurn` builds a `TurnBrief` from the owner’s question and confirmed facts. `TurnBrief` detects Lebanese Arabic, Modern Standard Arabic, Arabizi, English, and French. It identifies requested formats, explicit length limits, references to earlier turns, and possible contradictions with confirmed memory. | `TurnBriefTest`, `ArabiziTest`, `ChatTurnTest` |
| Answer review | `AnswerQuality` checks the parsed answer for requested shape, length limits, and unsolicited closing offers. Citation and factual verification have their own checks. `ChatTurn` can also route deep analysis through `DeepResearchEngine`. | `AnswerQualityTest`, `ChatTurnTest`, `AnswerSourceFlowTest` |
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

Two runs use `only=COGNITION`, `judge=1`, and `enforce=0`. The report will record hard-rule passes, factual-accuracy scores, and per-scenario agent usage and elapsed time from the published artifacts.

### Answer-key correction

The original CG12 key gave 1948 as the year Lebanon joined UNESCO. UNESCO records membership beginning on 4 November 1946. Corrected the key to `YEARS=1945/1946` while leaving the prompt and both queued runs unchanged. The archived CG12 responses are scored against the corrected marker for the before-and-after comparison. [UNESCO country profile](https://www.unesco.org/en/countries/lb) · [UN membership register](https://www.un.org/about-us/member-states)
