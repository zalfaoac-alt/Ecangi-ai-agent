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

## Controlled integration with eagle-final-premerge (Kover counts only)

Owner approval: explicit, 2026-12-24 11:18 (Asia/Beirut), for these exact counts on integration-staging-predictive only. It is not an
acceptance of the integration and not an authorization to transfer, merge or publish.
Why: the counts of Predictive Intelligence 494c059b and eagle-final-premerge e2b7a6e3 were each recorded for their own code; the merged
code has more lines than either. Both ratios rise against eagle-final-premerge. Its Detekt limits are kept unchanged; source_sha is
unchanged; no rule, suppression, exclusion, enforcement script or workflow was changed.

Measured on CI run 51547262242 (Minimal Core), head 3c6c0def9897aaa35780fe4d0abb5bce78d0db5b, repeated in run 51547284079 with the same
counts. Both failed only at the denominator check.
detekt.xml 5b6aff8b948a80678d76c24027697c7fa8e920fbb5f900314a70392913352564
reportDebug.xml 9df3d9fdf43ccdde3dfa8a8aad5cba05f1ac1c778fad20d1b656821ed7e0aefe
JUnit on that run: 3780 passed, 0 failed, 1 skipped.

| Measure | eagle-final-premerge e2b7a6e3 | Recorded now |
| --- | --- | --- |
| Kover :app LINE | 21249/30376 (69.9533%) | 21754/31059 (70.0409%) |
| Kover :app BRANCH | 20089/32438 (61.9305%) | 20538/33002 (62.2326%) |
| Detekt total | 6703 | 6697 measured (limits stay at 6703) |

Integer check new_covered x old_total >= old_covered x new_total: LINE 660799504 >= 659972691; BRANCH 666211644 >= 662977178.
Evidence recorded before by eagle-final-premerge, kept here: measured_sha d0e82867ba5ed937e6fec26c4ed0d7334e9fc120,
detekt.xml 189a4591dbcd7bada59ff29cc5ff4ffdc3e0a6a843199a53bc770fa641e5adb8,
reportDebug.xml 0edfe8eb2ee2f24a78d656b0a535cc23db985edc28da8bdb9d10ebc080574500.

## Refreshed on the closed phase 1, 2026-12-24

1fee8db5 merged onto eagle-final-premerge 6c82c3f3 (Memory Recovery and Advanced Learning, accepted and merged). Only the three
quality metadata files conflicted; phase 1's floor is the starting point. In CleanChatScreen.kt declarations were joined on one
line for the 300-line rule. Reviewed again against the defects proven in phase 1:
- The review screen wrote its state wherever the work ended; in the test environment that is a worker thread, the cause that
  corrupted HealthDialog's composition under load. It changes on the main thread only now.
- Consent has no second copy that could disagree: preferences plus a durable revocation marker, and any doubt means no consent.
- The new local stores hold consent and fingerprints only, are declared in StoreCatalog and never restored to another phone.
- A radar state saved by an earlier build has no scan identity and is not treated as current until the next scan.

Measured by the official gate, run 51673291945 on ff6ce69b3f9592a7d02b90bffef79f7c146a960e, which stopped only at the denominators.
detekt.xml 41e86aec52158f0127dfd7bad73d5ea6f653691e3daa0c9744eb1aa6f0aa7976
reportDebug.xml 2a96e033c60b1ba83b29c5f7c53c25e0c3bb72bf8c29e7c75b89d5a7f9fc12f3
LINE 22423/31618 (70.9185%) -> 22928/32299 (70.9867%), BRANCH 21136/33657 (62.7982%) -> 21585/34221 (63.0753%), Detekt 6669 -> 6667
(MaxLineLength 4149 -> 4147, no other rule moved). No threshold lowered.

## PI-FENCE-01, 2026-12-25

Dot's audit of cf399af8, branch audit/dot-cf399af8-20261225 (57816133), merged; his file only got explicit imports. The revision of
the sources was compared before the last checks, and neither the promises screen nor a restore took part in the fence: a promise
marked done, or a restore begun, in that moment still led to an alert. EvidenceOrder gives them one order. A change announces
itself before it touches storage and when it ended; the alert compares and is dispatched while no change can begin. The lock is
held for the announcement only, so Stop never waits for storage. It covers promises (both write paths), the radar state, the
owner's facts and every restore. The permission is asked before the final check.

Measured by the official gate, run 51681888452 on 6d26e9277e3c2e4170fe96eac8464a6f56db601c, which stopped only at the denominators.
detekt.xml ff0ec71a59c3e660f4ec4d70ce46aec76a028e00ca7b3495edcd5b504619bfac
reportDebug.xml 1715bde518481a672fb3b131fa7b2e90fef7405370a93483b7361e78f165dd9d
LINE 22928/32299 -> 22942/32313 (70.9993%), BRANCH 21585/34221 -> 21591/34227 (63.0818%), Detekt 6667 unchanged in every rule.
No threshold lowered.
