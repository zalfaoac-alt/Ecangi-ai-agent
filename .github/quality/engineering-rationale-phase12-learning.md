# Engineering rationale: floor change for phase12-learning

Measured on code commit 575b79d2 (CI run 50689390991, artifact quality-ratchet-evidence, id 17392215103). Every
number below is computed from that artifact's original XML and from the previous floor file on this branch (base
e6c9214c, remove-voice); none is typed by hand.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 13969/20691 (67.51%) | 14020/20746 (67.58%) |
| Kover :app BRANCH | 13357/23045 (57.96%) | 13413/23121 (58.01%) |
| Detekt total | 6075 | 6066 (-9) |

Detekt findings by rule that changed (all down; phase 12 rewrote cognitive/Lessons.kt with shorter lines, named
constants and smaller methods):

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| MagicNumber | 1147 | 1144 | -3 |
| MaxLineLength | 3737 | 3731 | -6 |

Why the floor moves: the production line count changed (phase 12 extends cognitive/Lessons.kt and Situation.kt), so
the Kover denominator differs by construction; the covered-line and covered-branch ratios both rose. No rule rose, no
finding was hidden, no rule was suppressed, no Detekt baseline file was added.

Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit (GPT) is required before the phase is closed.
