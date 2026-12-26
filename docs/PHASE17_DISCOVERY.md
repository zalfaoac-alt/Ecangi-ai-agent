# Phase 17: Autonomous Discovery and Innovation Engine

Package `org.ecangi.agent.iaaa.discovery`, branch `cognition-17-discovery`, base ea6894e0. Only added files; not
connected to the app. Read on 2026-12-26: papers as abstracts and extracts; packages and licences opened.

Eagle's Insight Engine already creates unusual ideas, combines fields, searches the current literature, checks sources
and names the biggest risk. It ends at a checked idea. This phase adds what comes after: a prediction that can fail,
an experiment, elimination, and a worth that counts only what is certain.

| Order of the owner | Where |
| --- | --- |
| ideas, combining fields, current research | existing Insight Engine and deep research; `InsightBridge` takes over their result |
| experiments and simulation, safely | `Experiment`, `PairedSimulation`: reviewed code chosen by name, bounded trials, time limit, Stop |
| hidden relations | `PatternFinder`: relations of any shape, confirmed on data not looked at before; never called a cause |
| test hypotheses, drop the unsupported | `DiscoveryEngine`, `BettingEvidence`, `FalseDiscovery` |
| sources and measured value | `Finding`: sources, search result, trials, certain gain, `worth` |

## Sources and choices

| Need | Taken | Licence, version | Check |
| --- | --- | --- | --- |
| refute instead of confirm | POPPER, arXiv 2502.09858 (the idea; its agent runs model-written code, which Eagle must not do) | MIT, popper_agent 0.0.5 | tests |
| evidence that survives looking often | testing by betting, arXiv 2010.09686 | MIT, confseq 0.0.11 | equal to the reference bets on 40 series |
| many ideas at once | e-BH (Wang and Ramdas 2022), bounds after selection (Xu, Wang, Ramdas 2022) | papers | simulation |
| relations of any shape | distance correlation (Szekely et al. 2007) | MIT, dcor 0.7 | equal on 30 data sets |
| separate random seeds | SplitMix64 | paper; same constants as Java | equal to java.util.SplittableRandom |

Not taken: the package `expectation` 0.6.1 (GPL-3.0 with a further restriction), The AI Scientist (arXiv 2408.06292;
writes and runs its own code), Monte Carlo tree search over ideas (no reliable score before an experiment has run).
Nothing was copied; no dependency is added.

## Measured: SIMULATION with known truth

20 ideas, 5 real (gain 0.15), at most 400 trials each, 300 rounds.

| Method | False among findings | Real ideas found | Trials |
| --- | ---: | ---: | ---: |
| test each idea alone, look every 20 trials, stop at the first "yes" | 38.3 % | 99.7 % | 5,438 |
| engine, promised at most 5 % | 0.3 % | 69.0 % | 6,822 |

The price is visible: the engine misses about a third of the real ideas at this budget and calls them inconclusive.

A defect was found this way. In the first run the engine had 11.7 % false findings. Neighbouring seeds of Kotlin's Random
are related, so the trials were not independent. `TrialSeeds` corrects it and has its own test.

With no relation in the data, `PatternFinder` confirmed something in 4 of 200 runs (level 5 %).

## Limits and NOT VERIFIED

- A trial without a result counts as the worst case for every conclusion, because results may be missing exactly when
  they are bad (found by Dot's audit). Many failures therefore make an idea inconclusive, never supported.
- A result that arrives after Stop is not used. In 400 simulated runs the stated certain gain was never above the true one.
- "Not found in the search" is never reported as new.
- No real idea of the owner has been tested yet, and no gain with a real model has been measured (paid calls).
- No Android code, so nothing was run on a device.

## Connecting it later

The owner asks for ideas, the Insight Engine delivers them, the model proposes a prediction, and he sees it before the
trials start. The first real experiments could compare settings on Eagle's own exam questions. This is a separate step
after acceptance and his permission.
