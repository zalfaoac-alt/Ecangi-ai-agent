# Engineering rationale: floor change for phase12-learning

Measured on code commit c92eb210 (CI run 50762264986, artifact quality-ratchet-evidence, id 17421855042; detekt.xml sha256
526864f1fed1af9448ee18e8c97c9657f6d0c7c6e8d59a5d6a2f95ca5af19936, reportDebug.xml sha256
0b480e2ab47b8f971402e9c920438207b71b2da56be5fc912b87d0fcb5dd2406). Every number below is computed from that
artifact's original XML and from the floor file of the branch base (e6c9214c, remove-voice); none is typed by hand.

Why the floor is re-measured: quality_ratchet requires the floor's Kover denominators to equal the measured ones
("denominator differs from the reviewed module"), so each production-code change re-measures it from its own run.
Measurements so far: 575b79d2 (run 50689390991), 14967a30 (run 50690583077, artifact 17392291778; that run failed
because the floor then in force came from 575b79d2: LINE 20746 vs 20756 measured), c042b71c (run 50760981339,
artifact 17419624040; same reason, BRANCH), and this one (c92eb210, LINE).

| Measure | Base floor (e6c9214c) | New floor |
| --- | --- | --- |
| Kover :app LINE | 13969/20691 (67.5124%) | 14046/20775 (67.6101%) |
| Kover :app BRANCH | 13357/23045 (57.9605%) | 13455/23169 (58.0733%) |
| Detekt total | 6075 | 6065 (-10) |

Integer checks used by quality_ratchet.compare (covered_new x total_base >= covered_base x total_new):
- LINE: 14046 x 20691 = 290625786 >= 13969 x 20775 = 290205975
- BRANCH: 13455 x 23045 = 310070475 >= 13357 x 23169 = 309468333

Detekt findings by rule that changed (all down):

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| MagicNumber | 1147 | 1144 | -3 |
| MaxLineLength | 3737 | 3730 | -7 |

No rule rose, no finding was hidden, no rule was suppressed, no Detekt baseline file was added.
Limitation: written by Claude, who also wrote the code; an independent audit (GPT) is required before the phase is closed.
