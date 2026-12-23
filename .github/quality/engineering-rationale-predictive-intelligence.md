# Engineering rationale: Predictive Intelligence combined with eagle-final-premerge (Kover counts only)

Owner approval: explicit, 2026-12-23 11:46 (Asia/Beirut), for these exact counts on integration-staging-predictive only, after GPT
confirmed the arithmetic. This replaces the record of the earlier candidate 4e48bc2d, which its audits rejected.

Why: the checker accepts only the reviewed Kover denominators, and this phase adds production files to the floor of e7326f86.
Both ratios rise. Every Detekt limit is unchanged. No rule was disabled; no suppression, exclusion or Detekt baseline was added; no
enforcement script or workflow was changed for this record.

Measured on CI run 51228487300 (Minimal Core), head acbdbdd369a6903c4944e6c5b2cbef3bf71d76fa. It failed only at the denominator check.
detekt.xml bb8c56e4ee804d83eb51588df442d06b53eecb134174277d4940a64d47af7464
reportDebug.xml ed0ffea2600511536a931936962e80f8e681ba6944fe4a8497c51f0a09448336
JUnit on that run: 3282 passed, 0 failed, 1 skipped. After the measurement only tests were added (PredictiveConcurrencyTest).

| Measure | Previous floor (e7326f86) | Recorded now |
| --- | --- | --- |
| Kover :app LINE | 19805/28394 (69.7507%) | 20274/29046 (69.7996%) |
| Kover :app BRANCH | 18611/30916 (60.1986%) | 19010/31450 (60.4452%) |
| Detekt total | 6705 | 6702 measured (limits stay at 6705) |

Integer check new_covered x old_total >= old_covered x new_total: LINE 575659956 >= 575256030; BRANCH 587713160 >= 585315950.

Replaced assertion: `endedAlertsArePrunedOnlyAfterACompleteRead` (added with fff7e30c, never in an accepted candidate) asserted the faulty
A-1 rule. `anAbsentAlertStaysRememberedUntilTheLedgerIsFull` and `anItemThatIsBrieflyAbsentDoesNotAlertAgainWhenItReturns` replace it.
Its valid part, that items known before an incomplete read do not alert again, still holds and is now covered by those two tests.
