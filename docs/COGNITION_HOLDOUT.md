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

| Category | Baseline hard passes |
| --- | ---: |
| Supplied calculations | 4/5 |
| Planning | 2/5 |
| Clarification | 0/5 |
| Saved memory | 4/5 |
| Public facts | 5/5 |
| Two-source questions | 5/5 |
| Sourced calculations | 3/5 |
| Public premise checks | 4/5 |
