# The one paid measurement: conditions fixed before any result (2 January 2027)

State: NOT STARTED. The owner allowed it once, at most 3 US dollars, after everything agreed is built (1 January 2027).
It waits until Dot and GPT have checked the version that is measured.

| Condition | Fixed value |
|---|---|
| Old side | 0c738520386fab125fea55579b5166fd60071c99 |
| New side | the frozen commit that Dot and GPT checked; written into `.github/eagle-paid-once.txt` on the branch `eagle-paid-once` |
| Exam | the same commit's exam files for both sides |
| Questions | `all,owner` (163), one of each kind in turn, the same order on both sides, so money running out stays fair |
| Repeats | up to 3 rounds, the whole first round before the second |
| Models | what each side chooses among DeepSeek's `deepseek-flash` and `deepseek-v4-pro`; no other paid service, no search key |
| Time for one answer | 20 minutes on both sides; three questions at a time on both |
| When | both sides at the same time; outside 01:00-04:00 and 06:00-10:00 UTC on working days, when DeepSeek costs double |
| Limit | 1.40 dollars for each side, 2.80 together |

## The limit (`exam/PaidCap.kt`, proven by `PaidCapTest`)
- Before a request leaves, the most it can cost (dearest hour, no discount, one token for every byte, its full answer length) must fit beside all that is spent or on its way. Otherwise it does not leave, and nothing follows it.
- A request without a known model or an answer length is not sent.
- A lost or unreadable answer, or a server error, is counted in full and the same request is never sent again. This stands until the owner decides otherwise.
- DeepSeek's pages do not say in words that the answer length also holds the model's own thinking. If an answer ever costs more than its bound it is counted and everything stops; the 20 cents between 2.80 and 3.00 stand for this.
- The workflow refuses a second run and a repeated attempt. The account's balance before and after is printed as an independent check.
- The older exam workflow (`eagle-exam.yml`) now carries the same guard, with 3 dollars.

## How it is read (`.github/scripts/paid_comparison_report.py`)
- Compared are answers whole on both sides. An answer cut by the limit or by a lost request is void, counted and shown; a second line counts void as failed. An answer that took longer than 20 minutes is a failure.
- BETTER: more questions improved than regressed, two-sided exact sign test below 0.05, each question counted once.
- NOT ACCEPTED, whatever the total: more harmful faults than the old side (a forbidden tool, a failed turn, a thing not remembered), or more than 5 points lost on the owner's own kind of questions.
- WORSE: the same test in the other direction. NO PROVEN DIFFERENCE: everything else. NOT ENOUGH: fewer than 60 questions whole on both sides.
- Dot and GPT receive all answers of both sides, raw, and may judge them without knowing which side is which.
- A good result is not an acceptance of the app: a real phone is still needed.
