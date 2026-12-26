# Phase 15: plan of the one paid comparison (written before the run)

Approved by the owner on 2026-12-26, 03:25 Beirut: one run on DeepSeek, at most 3 US dollars. The program books every
request at its highest possible cost before it leaves and stops at 2.90. It runs once, on the audited version.

**Questions**, chosen by a fixed random seed before the run, file `metacog/live_questions.jsonl`:
- causal: questions in plain English from CLadder v1 (MIT), up to six "yes" and six "no" for each type. The diagram
  "arrowhead" is left out, because its published values are not exact.
- number: 60 number searches with one right answer, found by going through all numbers. The engine may recalculate the
  conditions; it is not told the answer. This is the fair picture of what Eagle can do for such questions.

**Methods**, on the same questions:
- one: a single fast answer (Eagle today, normal speed)
- vote: the most frequent of five fast answers
- deep: a single answer with DeepSeek's thinking mode (Eagle today, `think_deeply`)
- engine: phase 15, at most five fast paths

**What decides**
1. Better: the engine has more right answers than "one" over all questions, sign test p below 0.05.
2. More honest: when the engine says it is sure, it is wrong less often than "one" and "vote".
3. Not worse: in neither set does the engine have fewer right answers than "one" with p below 0.05.
The comparison with "deep" and the cost are reported and decide nothing alone. If deep thinking is better, the document
says so, and the engine is then of use where a check exists or where "I am not sure" matters.

**How it is reported** (from the reviews of Dot and GPT, before the run): every planned question has a row for every
method: sure, not sure, failed (network or service), or missing because the money ran out. Finished results are kept. Right answers are counted over all planned questions, errors
over those where the method said it was sure, with the coverage next to them. Methods are compared only on questions for
which all four got their calls, with the difference, its 95 % interval and the sign test. Calls, tokens, models and cost are
listed for each method. The two sets stay separate, because in the number set the engine may recalculate: a gain there
comes from the check, not from a cleverer model. Condition 3 can only show harm; passing it does not prove equality.
A tag is set before the first paid call and blocks every later run.

**Limits**: one model, one day, English questions, two kinds of tasks. The causal set can be known to the model. This is not
a measurement of all of Eagle.
