# Phase 15 version 2: plan of the second paid comparison (written before the run)

Approved by the owner on 2026-12-26 at 17:09 Beirut: 300 questions, one run on DeepSeek, at most 3 US dollars, prepared
and audited for free first. Every request that leaves is booked at its highest possible cost; one booking is one request on
the network, and a repeat that the network library starts by itself is refused. Only a receipt that makes sense replaces
the highest cost. A receipt above its booking closes the purse for good. The program stops at 2.90. Expected cost: about
2 US dollars. The booking follows the price list; the real bill is not verified by it. A tag is set before the first paid call and blocks every later run.

**Question to answer.** Does Eagle give more right answers on cause-and-effect questions with the phase 15 calculator than
with the deep thinking it has today? And does the model write the question down correctly for the calculator?

**Questions.** 300 from CLadder v1 (MIT), 30 of each of its 10 types, 15 "yes" and 15 "no" each, chosen by a hash
(`select.py`). None comes from a model used in development, in the first paid run or in the independent audit. Left out
before the choice, by a separate exact calculation from the published models, not by Eagle's calculator: labels that
contradict their own model, values within 0.02 of the border (the rounded numbers in the text cannot decide them), and
ETT questions of three stories whose wording says the opposite of the label. The program prints how many of each. So this is a balanced and
somewhat easier part of CLadder, not a sample of all of it.

**Methods**, on the same questions:
- deep: one answer with DeepSeek's thinking mode (Eagle today, `think_deeply`)
- engine: phase 15 v2. A fast call writes the form, the calculator answers from it, and that answer meets the *same*
  first deep answer. If they differ, one more deep answer decides.
Because the first deep answer is shared, a difference can only come from the calculator and the one further deep path it
causes. This saves money and leaves out the chance differences between two separate deep answers.

Both methods read an answer in the same way ("Yes." is a yes), so a difference in wording is neither gain nor loss.

**What decides**
0. Enough: all 300 have a row, at least 285 were completed, and at least 27 of the 30 of every type. Otherwise the
   report says INCOMPLETE and claims neither gain, harm nor good reading. Even then a claim about all 300 must hold when
   every lost question went the other way. Only a first deep answer that did arrive limits this: where deep was wrong,
   the engine cannot have lost, and where it was right, it cannot have won. The numbers for the compared questions alone
   are shown as such.
1. Gain: the engine is right on more questions than deep, exact two-sided sign test p below 0.05. Otherwise: not proven.
2. Reading: where the calculator gives an answer, at least 95 % are right; a question whose reading is not known because
   of a lost call counts as wrong here. How often it gives none is shown next to it.
3. Harm: the engine is right on fewer questions than deep with p below 0.05.
All other numbers, also those by type, are reported and decide nothing. "Not proven" is not the same as "no gain": if the
true gain is 3 points or less, 300 questions often cannot show it.

**How it is reported.** One row for each question, with the model's own words. A call that fails for any reason
(network, unreadable reply) is repeated once as a new booking. If it is lost again, or the time limit ends the call or
the pause before the repeat, the question is shown as failed, by type, and compared for neither method; a deep answer
that did arrive is still counted for deep alone. A deep call that the provider answered with its fast model is counted
and shown. Cost for the form calls and the deep calls separately.

**Changed since the accepted module 5bd90b14**, before any paid call: the instruction to the reader now names the exact
keys of every kind and shows two examples, and one code fence around the whole reply is taken off. The strict reading, the
calculator and the engine are unchanged. No real model has seen this instruction yet; this run is its first test.

**Limits.** One model, one day, English, one published set that the model may know. Not a measurement of all of Eagle, and
no phone.
