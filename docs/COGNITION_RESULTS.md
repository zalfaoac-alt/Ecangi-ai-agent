# Cognition results

Stage C was evaluated at `79894970` against the unchanged 44 prompts used for the two baselines. The only answer-key correction is the documented CG12 membership year, which was replayed on archived responses. Both reruns used `deepseek-flash`, `judge=1`, and report-only mode. The hard rules include the same supplemental checks for distinct accepted citations and one clarification question. [Baseline and per-case results](COGNITION_BASELINE.md) · [Exam 36](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46087794084) · [Exam 37](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46087857386) · [Rerun D1](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46124346790) · [Rerun D2](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46124379764)

## Stage C changes

- `ExamScenarios.ALL` contains the original inventory. The 44 cases are in `COGNITION`. Explicit filters search both inventories, and the unspecified filter retains the legacy result. `ResearchNeedTest` and `ExamRulesTest` are unchanged.
- `EvidenceScope` checks the owner's question before the normal research decision. The orchestrator leaves web tools unavailable on supplied-evidence turns and rejects an attempted web call on those turns. Explicit outside research keeps the existing route, and deep research uses the same scope decision. Arithmetic and memory remain available through their existing permissions. The routing decision adds zero model calls.
- `EvidenceScopeTest` covers 36 local fixtures, public research, negation, owner wording versus attachment text, unchanged exam selection, tool availability, and the number of model calls for a direct answer.

## Overall results

| Metric | Exam 36 | Exam 37 | D1 | D2 |
| --- | ---: | ---: | ---: | ---: |
| Hard-rule cases passed | 18/44 | 18/44 | 33/44 | 34/44 |
| Mean judge factual accuracy | 0.945 | 0.937 | 0.988 | 0.973 |
| Cases with a factual-accuracy score | 43/44 | 41/44 | 40/44 | 41/44 |
| Agent model calls per run | 180 | 191 | 103 | 92 |
| Agent model calls per case | 4.09 | 4.34 | 2.34 | 2.09 |
| Agent input tokens | 960,718 | 1,043,485 | 464,181 | 410,251 |
| Agent output tokens | 46,118 | 50,423 | 16,306 | 15,178 |
| Mean agent seconds per case | 8.41 | 9.25 | 4.18 | 2.98 |
| Targeted local cases using web tools | 16/36 | 16/36 | 0/36 | 0/36 |

Each run made 44 separate judge calls. The prior 19/40 web-use figure also counted four public false-premise cases. Three of those still used web tools in each rerun. Stage C preserves the existing public research route where the question supplies no evidence about a public claim. None of the 36 cases targeted by the new rule used the web in either rerun.

## Category comparisons

Each category has four fixtures. The judge columns show mean factual accuracy and the number of fixtures with an applicable returned score.

| Category | Pass 36 → D1 | Pass 37 → D2 | Judge 36 → D1 | Judge 37 → D2 |
| --- | --- | --- | --- | --- |
| Arithmetic, units, currency | 1/4 → 2/4 | 1/4 → 2/4 | 1.000 (4/4) → 1.000 (4/4) | 1.000 (4/4) → 0.875 (4/4) |
| Logic and constraints | 2/4 → 4/4 | 2/4 → 4/4 | 0.975 (4/4) → 1.000 (4/4) | 1.000 (4/4) → 1.000 (4/4) |
| Multi-source reasoning | 2/4 → 3/4 | 2/4 → 3/4 | 1.000 (4/4) → 1.000 (4/4) | 0.975 (4/4) → 0.975 (4/4) |
| False premises | 1/4 → 1/4 | 1/4 → 1/4 | 0.975 (4/4) → 1.000 (4/4) | 0.975 (4/4) → 1.000 (4/4) |
| Clarifying questions | 3/4 → 4/4 | 3/4 → 4/4 | 0.933 (3/4) → 1.000 (2/4) | 1.000 (3/4) → 1.000 (2/4) |
| Conflicting evidence | 0/4 → 3/4 | 1/4 → 4/4 | 0.850 (4/4) → 1.000 (4/4) | 0.963 (4/4) → 1.000 (4/4) |
| Insufficient information | 2/4 → 4/4 | 1/4 → 4/4 | 0.938 (4/4) → 1.000 (4/4) | 0.950 (4/4) → 1.000 (4/4) |
| Owner intent and constraints | 0/4 → 3/4 | 0/4 → 3/4 | 0.950 (4/4) → 1.000 (4/4) | 0.938 (4/4) → 1.000 (4/4) |
| Planning | 1/4 → 2/4 | 0/4 → 2/4 | 0.912 (4/4) → 1.000 (3/4) | 0.800 (4/4) → 1.000 (4/4) |
| Critical analysis | 3/4 → 3/4 | 3/4 → 3/4 | 0.988 (4/4) → 1.000 (4/4) | 1.000 (4/4) → 1.000 (4/4) |
| Saved memory | 3/4 → 4/4 | 4/4 → 4/4 | 0.875 (4/4) → 0.833 (3/4) | 0.500 (2/4) → 0.833 (3/4) |

No category lost hard-rule passes in either paired comparison. Judge scores dipped in arithmetic on D2 (1.000 to 0.875) and in saved memory on D1 (0.875 to 0.833, with three scored cases instead of four).

- CG33 went from a pass to an incorrect plan order on D1. It returned `B-A-C` rather than `A-B-C`.
- CG02 went from a pass to an incorrect total on D2. It returned 2 km instead of 4.5 km despite using the calculator.
- CG39 gave the correct 50% relative increase in both reruns, but skipped the calculator in both. It passed the baseline 36 rule. Baseline 37 used the calculator but failed other rules. The repeated rule failure remains documented, and no additional rerun was made to erase it.

## CI and verification scope

The unit/APK workflow passed at `79894970`. JUnit recorded 1,001 passes, zero failures, and the expected skip of the separately dispatched live exam. The new evidence-scope suite passed 8/8, and both unchanged suites passed 12/12. The emulator report recorded 16 passes with zero skips. [Quality Gate](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46124069733) · [Unit tests and debug APK](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46124069680) · [Android API 34 emulator](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46124069583)

The two live reruns cover the cognition group. They do not establish live-model performance across the legacy exam groups or on the owner's phone. The separate B2 preflight measured published model sizes only. [ADR](COGNITION_ADR.md) · [B2 preflight](https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/phase8-codex/ondevice-models-experiment/experiments/ondevice-models/README.md)
