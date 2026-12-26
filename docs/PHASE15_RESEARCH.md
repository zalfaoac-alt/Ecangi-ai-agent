# Phase 15: research and choices

Read on 2026-12-26, before the code. "Verified" means that the package or repository was opened and its licence read.
Papers were read as abstracts and search extracts, not in full, unless stated. Reported gains are the authors' own.

## What was taken

| Need | Source | Licence, version | What Eagle takes | How it was checked |
| --- | --- | --- | --- | --- |
| When to stop thinking | Adaptive-Consistency, arXiv 2305.11860 | MIT, PyPI 1.0.0, verified | the Beta stopping rule, in Kotlin | equal to the reference on its own output; exact arithmetic for whole votes |
| Worth of agreement | arXiv 2603.06612 (errors of language models are correlated, votes amplify shared mistakes); design effect after Kish | paper and textbook formula | votes of one model are discounted; agreement is never called proof; questions of fact are not put to a vote | tests and simulation |
| Choice of strategy | Meta-Reasoner, arXiv 2502.19918 (contextual bandit over strategies) | paper | a bandit per kind of question, without randomness, on Eagle's existing Wilson interval | tests |
| Claims, reasons, revision | de Kleer 1986 (assumption-based TMS), Doyle 1979 | published algorithm | the ledger of claims; new: an assumption never defeats an observation | equal to exhaustive enumeration on 400 random ledgers |
| Cause and effect | Pearl, back-door and front-door criteria. References: pgmpy 1.1.2 (MIT, verified), networkx 3.7 | the libraries are Python and are used only to produce test data | the two criteria and formulas in Kotlin | 1,349 random diagrams, no difference |
| Outside benchmark | CLadder v1, NeurIPS 2023, github.com/causalNLP/cladder | MIT, verified | 600 of its models as a test file | all 6,440 non-deterministic models run locally |

## What was compared and not taken

| Topic | Source | Reason |
| --- | --- | --- |
| Monte Carlo tree search | AB-MCTS, arXiv 2503.04412; TreeQuest 0.3.3 (Apache-2.0, verified) | the authors say it depends on a score evaluator and gains mostly at larger budgets. Eagle has 3 to 8 calls and no general scorer. Worth another look where a decisive check exists. Dot also tested mctreesearch4j 0.0.4 (Kotlin, MIT): it runs one iteration more than asked and has no seed |
| Test-time compute, adaptive inference | optimal stopping 2510.01394, bandit allocation 2506.12721, ReASC 2601.02970 | they need reward scores or token confidences that Eagle's providers do not supply uniformly |
| Sequential test for agreement | ConSol, arXiv 2503.17587, PyPI 0.3.0 | the package states no licence; same purpose as the rule taken |
| Self-reported confidence | arXiv 2604.19809, 2605.24299 | current results argue against relying on a model's own estimate; Eagle uses outside checks instead |
| Full identification (ID algorithm) | DoWhy 0.14 (MIT, verified) | larger than needed now. Eagle says "unknown" where its two criteria do not decide |
| Recursive self-improvement, meta-learning, evolutionary algorithms | survey 2607.07663; Darwin Goedel Machine 2505.22954; GEPA 2507.19457 (MIT, 0.1.4, verified) | phase 16. The survey ranks formal verifiers as the strongest signal and self-assessment as the weakest; this phase follows that order |
| Automated scientific discovery | POPPER 2502.09858 (MIT on PyPI, 0.0.5) | phase 17: hypothesis tests with controlled false alarms |
| AGI and ASI | From AGI to ASI, 2606.12683; limits of self-improvement, 2601.05280 | they describe pathways and limits. Nothing in them is an algorithm that could be built into an app; no claim of AGI or ASI is made |

## Why Kotlin and not the libraries themselves

All of them are Python and pull in numpy, pandas or a graph library. Eagle runs on a phone and must not depend on a
server. No new dependency is added. Ideas and formulas were reimplemented; no source code was copied. The CLadder test
data is redistributed under its MIT licence, with the notice in the file next to it.
