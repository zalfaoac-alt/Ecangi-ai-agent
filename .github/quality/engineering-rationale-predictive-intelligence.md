# Engineering rationale: Predictive Intelligence integration (Kover counts only)

Owner approval: given explicitly on 2026-12-23 at 01:50 (Asia/Beirut) for these exact counts on integration-staging-predictive only,
after GPT recommended a controlled rebaseline.

Why: the checker accepts only the reviewed Kover denominators, and this phase adds production files. Both ratios are higher than the
floor they replace. Every Detekt limit is unchanged. No rule was disabled; no suppression, exclusion or Detekt baseline was added;
no enforcement script or workflow was changed for this record; no test was removed.

Code: 4a81d96178901a76e87a26bced7aef6cba788eaf = merge of the accepted d8e0a74e into 6c4671bb, the R1 alert ledger fix, and the
quality-only batch.
Measured on CI run 51197704783 (Minimal Core), head ef13093aac5d6ff64c7d2d14223ddff1334f0d8a,
an audit-only child of that code. That run failed only at the ratchet denominator check.
detekt.xml c68a2a7339b6e0e1017039125c724cce26a7b45383f2a8c43735bd46b309d9ed
reportDebug.xml 11759264ae195de50b1c423e46c3d45c0d1ada19f4ba90f0d0fe25304f721f38
JUnit on that run: 3157 cases, 0 failed, 0 errors, 1 skipped.

| Measure | Previous floor | Before the batch (535ec212) | Recorded now |
| --- | --- | --- | --- |
| Kover :app LINE | 19201/27545 (69.7078%) | 19397/28093 (69.0457%) | 19648/28176 (69.7331%) |
| Kover :app BRANCH | 17989/29983 (59.9973%) | 18170/30475 (59.6226%) | 18362/30494 (60.2151%) |
| Detekt total | 6708 | 6797 | 6705 (limits stay at 6708) |

Integer check new_covered x old_total >= old_covered x new_total: LINE 541204160 >= 541007376; BRANCH 550547846 >= 548556566.
The coverage added by the batch comes from tests of the Predictive Intelligence package itself.

Scope: these counts are valid for this tree only. eagle-final-premerge has since taken in Provider Independence (f02b9466), so
combining the two needs its own measurement.
