# Engineering rationale: floor change for phase12-learning

Measured on code commit 14967a30 (CI run 50690583077, artifact quality-ratchet-evidence, id 17392291778). Every number below
is computed from that artifact's original XML and from the floor file of the branch base (e6c9214c, remove-voice);
none is typed by hand. This replaces the earlier phase 12 measurement on 575b79d2 (run 50689390991), made before the
deep-research lessons change and the AuditReportTest fix.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 13969/20691 (67.51%) | 14027/20756 (67.58%) |
| Kover :app BRANCH | 13357/23045 (57.96%) | 13421/23131 (58.02%) |
| Detekt total | 6075 | 6067 (-8) |

Detekt findings by rule that changed (all down; phase 12 rewrote cognitive/Lessons.kt with shorter lines, named
constants and smaller methods):

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| MagicNumber | 1147 | 1144 | -3 |
| MaxLineLength | 3737 | 3732 | -5 |

Why the floor moves: the production line count changed (phase 12 extends cognitive/Lessons.kt, Situation.kt and the
deep research entry), so the Kover denominator differs by construction; the covered-line and covered-branch ratios both
rose. No rule rose, no finding was hidden, no rule was suppressed, no Detekt baseline file was added.

The same commit shortens one comment line added to AuditReportTest in 14967a30 (121 characters), so the measured
MaxLineLength on the next run is expected one below this floor; the floor stays at the measured value.

Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit (GPT) is required before the phase is closed.
