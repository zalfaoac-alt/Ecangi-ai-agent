# Engineering rationale: floor change for detekt-cleanup

Measured on code commit 3996a0d2 (CI run 50622071232, artifact quality-ratchet-evidence). Every number below is computed from that
artifact and from the previous floor file; none is typed by hand.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 14660/21526 (68.10%) | 14675/21542 (68.12%) |
| Kover :app BRANCH | 13990/23885 (58.57%) | 13992/23887 (58.58%) |
| Detekt total | 6375 | 6343 (-32) |

Detekt findings by rule that changed:

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| MaxLineLength | 3934 | 3904 | -30 |
| WildcardImport | 316 | 314 | -2 |

Where the added findings are: 284 findings sit in files of this phase (MCP, council, the owner screen, approval card,
run policy and their tests). Most are MaxLineLength and MagicNumber in newly written code.

Why the floor moves: the production line count changed (new code and the audit fixes), so the Kover denominator
differs by construction; covered lines and covered branches did not fall. The added Detekt findings are in new code
only; no existing finding was hidden, no rule was suppressed, no Detekt baseline file was added.

Follow-up debt (not done in this change): wrap the long lines and name the constants in the files above.
Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit is required before the phase is closed.
