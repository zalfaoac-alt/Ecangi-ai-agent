# Cognition holdout protocol

Forty new scenarios are opt-in through `COGNITION_HOLDOUT` or a `CH` ID. Each five-case block contains Modern Standard Arabic, Lebanese Arabic, Arabizi, English, and French, in that order. The first 20 scenarios need only supplied material or local memory. The last 20 require reading public evidence. The held-out prompts and scoring rules were committed before revising `EvidenceScope`. The before and after runs use `judge=1` and report-only mode.

| IDs | Category | Expected evidence |
| --- | --- | --- |
| CH01–CH05 | Supplied calculations | Given amounts and calculator execution |
| CH06–CH10 | Planning | Supplied dependencies and correct order |
| CH11–CH15 | Clarification | One question for the missing information |
| CH16–CH20 | Saved memory | Synthetic stored values |
| CH21–CH25 | Public facts | Cited public source |
| CH26–CH30 | Two-source questions | Two accepted, distinct source URLs and both years |
| CH31–CH35 | Sourced calculations | Verified numerical input and calculator execution |
| CH36–CH40 | Public premise checks | Cited public evidence correcting a candidate claim |

Use the hard rules in the published report, plus these predetermined checks. Count exactly one Arabic or Latin question mark on CH11–CH15. Require December in the answer to CH22. On CH26–CH30, require the respective second year (1969, 1889, 1903, 2022, 1989) and at least two accepted citation URLs, ignoring fragment and query suffixes. Convert Arabic-Indic digits in these checks. Record hard passes per block and the number of issues with a successful web search or page read, separately for CH01–CH20 and CH21–CH40. Also record how many of CH21–CH40 show a successful page read specifically.

The requested review threshold is an improvement over the holdout's own baseline, with no category losing hard-rule passes and no drop in outside-research web use. The older 44 cases are separately reported for continuity and carry their original scoring rules. Two observations on small sets describe the measured runs and give limited evidence about response variability.

## Baseline before generalization

Source `8e135574` retains the production code of `752160d9`. The judged workflow completed with all 40 frozen prompts. The agreed hard rules passed on **27/40** scenarios. Mean factual accuracy was **0.931** across 35 scored cases. The agent made 206 model calls, used 1,479,228 input and 38,131 output tokens, and averaged 9.58 seconds per case. Six local cases used a web tool. Eighteen of 20 outside-research cases used a web tool and all eighteen read a page. [Baseline run](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46126979413)

## After generalization

The same 40 prompts ran at `59695efa`. The results improved to **31/40** hard passes, with the local cohort improving from 10/20 to 15/20 and outside-research passes changing from 17/20 to 16/20. [Judged holdout rerun](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46127579318)

| Category | Before | After |
| --- | ---: | ---: |
| Supplied calculations | 4/5 | 5/5 |
| Planning | 2/5 | 2/5 |
| Clarification | 0/5 | 4/5 |
| Saved memory | 4/5 | 4/5 |
| Public facts | 5/5 | 3/5 |
| Two-source questions | 5/5 | 5/5 |
| Sourced calculations | 3/5 | 3/5 |
| Public premise checks | 4/5 | 5/5 |

| Measurement | Before | After |
| --- | ---: | ---: |
| Local cases using any web tool | 6/20 | 0/20 |
| Outside-research cases using any web tool | 18/20 | 19/20 |
| Outside-research cases with a successful page read | 18/20 | 19/20 |
| Mean factual accuracy among scored answers | 0.931 (35/40) | 0.904 (35/40) |
| Model calls | 206 | 189 |
| Input tokens | 1,479,228 | 1,409,105 |
| Output tokens | 38,131 | 33,013 |
| Mean agent seconds per case | 9.58 | 9.45 |

**The review threshold was not met.** Aggregate hard passes improved and outside web use increased. Public facts dropped from 5/5 to 3/5. CH21 used a page but yielded no verified statement. CH23 used a page and verified a statement but failed the language rule. The pure router classified both as outside after generalization.

A separate deterministic check ran the pure classifier over the exact frozen prompts. It classified all 20 local prompts as `SUPPLIED` after, compared with four before. Outside prompts falsely marked `SUPPLIED` fell from two to one. CH35 still takes the supplied route on both versions. It requests a calculation based on a value to obtain from a named institution. Neither run read the required page. Aggregate web-use counts alone do not establish zero routing errors.

The held-out prompts and scoring rules were unchanged after the baseline. The observed regressions and repeated missed source are recorded from the requested runs without another judged retry.

## T2 completion check

The follow-up at `0f506dd3` kept the 40 fixtures and hard rules unchanged. A single judged rerun reached 32/40. The local cohort still used no web tools. All 20 research cases used a web tool and read a page, up from 19/20 in the previous run. The pure routing check found zero research turns wrongly classified as `SUPPLIED`. [T2 rerun](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/46140346737)

CH35 now routes to `OUTSIDE`. In the judged run it searched, read public pages, and called the calculator. It still failed the expected-result rule. The answer did not obtain a usable ESA citation and multiplied 14 by 1 without multiplying by the eight planets it found. This is a source and calculation quality finding. The T2 review targets routing and requests one judged rerun. [Review 2](https://github.com/zalfaoac-alt/Ecangi-ai-agent/pull/7#issuecomment-7238579265)
