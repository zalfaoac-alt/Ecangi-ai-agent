# T4 held-out baseline

The 75 requests were committed with five registers at `67a736cd`. The baseline evaluator was run on production at `b8328bf1` before changing production code. Each of the 15 groups tests a new situation for fact gathering, calculation, drafting, translation, clarification, device actions, file reading, recall, earlier-turn context or contradictions.

| Metric | Correct / total | Rate |
| --- | ---: | ---: |
| Intent | 21 / 75 | 28.0% |
| Route | 38 / 75 | 50.7% |
| Ordered tool guidance | 14 / 75 | 18.7% |
| Saved or earlier context when needed | 10 / 15 | 66.7% |
| Contradictions, including hypotheticals | 9 / 10 | 90.0% |

The probe reads the existing `ResearchNeed` route and the signals from `PhoneIntents`, `TranslationRequest`, `TurnBrief` and `DeepMemory.select`. It counts the existing corrective research prompt's search/read pair as guidance. Other tool choices stay up to the model and have no local ordered guidance. These are scores for local decisions and available context, not measurements of which tools a hosted model actually invoked or what it answered.

Measured with Kotlin 2.0.21 and JUnit 4.13.2. The local runner compiled the existing pure production sources, the verbatim pure memory-selection function and its types, and stubs for provider and envelope methods outside the scored paths. The test prints each observed result and the metric totals.
