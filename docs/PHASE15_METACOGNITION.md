# Phase 15: Advanced Metacognitive Reasoning Engine

Package `org.ecangi.agent.iaaa.metacog`, branch `cognition-15-metacognition`, base ea6894e0. Not connected to the app: no
existing production file is changed. Sources and choices: PHASE15_RESEARCH.md.

| Order of the owner | Where |
| --- | --- |
| several paths and strategies | `MetacognitiveEngine`, `Strategy`, `ModelPaths` |
| quality of conclusions, contradictions | `Agreement`, `Contradictions` |
| independent verification | `AnswerChecker`: a decisive check outranks any vote, a refuted answer never returns |
| limits of knowledge, fact or assumption | `BeliefLedger` (established, conditional, disputed, unsupported, unresolved), `Verdict` |
| strategy that fits the task | `StrategyBook`, `ThinkingPlan.firstOrder` |
| effort by difficulty | `ThinkingPlan.effort`, early stop |
| reconsider when evidence changes | `BeliefLedger.withdraw`, `contradict` |
| causes and scenarios | `CausalGraph`, `CausalEffect`, `ScenarioModel` |

## Measured

**Cause and effect, outside benchmark (CLadder v1, 6,440 models, truth enumerated exactly from their parameters).**

| Method | Right | Says unknown | Wrong |
| --- | ---: | ---: | ---: |
| taking the difference seen in the data for the effect | 4,322 (67.1 %) | 0 | 2,118 |
| engine | 5,640 (87.6 %) | 800 | 0 |

The 800 are the instrument diagrams, where the effect cannot be calculated from these data without further assumptions.
This measures the calculation from a given diagram. It does not measure whether a language model draws the right diagram
from a text. For the "arrowhead" diagram the published truth itself differs from exact enumeration by up to 0.20, so the
exact value is used for all.

**Thinking control, simulation only (20,000 questions; assumptions fixed before the first run, see ThinkingBenchTest).**

| Rule | Right | Says sure | Wrong when sure | Calls |
| --- | ---: | ---: | ---: | ---: |
| one answer | 61.7 % | 100 % | 38.4 % | 1.00 |
| vote of 8 | 79.3 % | 100 % | 20.7 % | 8.00 |
| Adaptive-Consistency, max 8 | 79.3 % | 55.0 % | 21.4 % | 6.83 |
| engine, no checks | 83.6 % | 10.2 % | 6.8 % | 7.80 |
| engine, half of the questions can be checked | 90.9 % | 54.1 % | 0.6 % | 4.77 |

Part of the gain comes from the assumption that a different method sometimes escapes a shared mistake. The simulation shows
how the rules behave, not how good a real model becomes.

## NOT VERIFIED

- any gain with a real model: that needs paid calls and the owner's authorization
- the discount for shared error (0.3) and the effort table: cautious settings, not measured on Eagle's own answers
- Android tests on a device: the package has no Android code

## Connecting it later

One tool, offered next to `think_deeply`, that builds `ModelPaths` from the current provider and runs the engine under the
existing spending meter and Stop. The model supplies the kind of question; no word list decides. This is a separate step
after acceptance and the owner's permission.
