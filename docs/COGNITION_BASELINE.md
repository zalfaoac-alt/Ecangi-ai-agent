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

The existing CI runs establish the build and test status above. Cognition quality, model latency, and real-device performance have no new measurements in this baseline. The definitions and acceptance criteria for stages A, B, B2, B3, C, and D were unavailable in the project material reviewed. Those criteria are needed to select the fixtures, metrics, model experiment, and decision to record in `COGNITION_ADR.md`.
