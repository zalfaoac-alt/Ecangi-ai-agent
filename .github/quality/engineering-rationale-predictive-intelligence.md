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

## PI-01 correction (Kover counts only)

Owner approval: explicit, 2026-12-23 21:37 (Asia/Beirut), for these exact counts on integration-staging-predictive only.
Why: the PI-01 correction adds 14 lines and 16 branches of production code. Both ratios rise. Every Detekt limit is unchanged; no rule,
suppression, exclusion, enforcement script or workflow was changed.

Measured on CI run 51418038888 (Minimal Core), head 8f7339bb36bb526e3d74296914d16f84e4f99eb4. It failed only at the denominator check.
detekt.xml 101b5308404a79ba5a14d39e35a05515eb89efca0627b6a73d20812ab53e0534
reportDebug.xml 39c9cb310ddeb44b5619a07fa8da8f9f848c12ccd7d72d3cbaf44eb42cceaf2c
JUnit on that run: 3299 passed, 0 failed, 1 skipped.

| Measure | Recorded before | Recorded now |
| --- | --- | --- |
| Kover :app LINE | 20274/29046 (69.7996%) | 20293/29060 (69.8314%) |
| Kover :app BRANCH | 19010/31450 (60.4452%) | 19034/31466 (60.4907%) |
| Detekt total | 6705 | 6703 measured (limits stay at 6705) |

Integer check new_covered x old_total >= old_covered x new_total: LINE 589430478 >= 589162440; BRANCH 598619300 >= 598168660.

## PI-01-R1 and PI-01-R2 correction (Kover counts only)

Owner approval: explicit, 2026-12-23 22:51 (Asia/Beirut), for these exact counts on integration-staging-predictive only. It is not an
acceptance of the correction and not an authorization to merge or publish.
Why: the correction adds 19 lines and 22 branches of production code. Both ratios rise. Every Detekt limit is unchanged; no rule,
suppression, exclusion, enforcement script or workflow was changed.

Measured on CI run 51431445035 (Minimal Core), head 5827793bf99c9462dbbdd54361d1edfa19b6b4a3. It failed only at the denominator check.
detekt.xml 3b4b4d37d84688cd0a52ec5d1ed92f578bc287818557979b0c1c7e210488079b
reportDebug.xml a442a5cd898409edd6817f2dce81251241a311d5b7201e12c44547aefcba7aa7
JUnit on that run: 3313 passed, 0 failed, 1 skipped.

| Measure | Recorded before | Recorded now |
| --- | --- | --- |
| Kover :app LINE | 20293/29060 (69.8314%) | 20310/29079 (69.8442%) |
| Kover :app BRANCH | 19034/31466 (60.4907%) | 19060/31488 (60.5310%) |
| Detekt total | 6705 | 6703 measured (limits stay at 6705) |

Integer check new_covered x old_total >= old_covered x new_total: LINE 590208600 >= 590100147; BRANCH 599741960 >= 599342592.
