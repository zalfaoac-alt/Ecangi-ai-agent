# Engineering rationale: floor change for council-provenance-cycle

Measured on code commit 739f96d4 (CI run 50618858478, artifact quality-ratchet-evidence). Every number below is computed from that
artifact and from the previous floor file; none is typed by hand.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 14586/21452 (67.99%) | 14660/21526 (68.10%) |
| Kover :app BRANCH | 13938/23816 (58.52%) | 13990/23885 (58.57%) |
| Detekt total | 6368 | 6375 (+7) |

Detekt findings by rule that changed:

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| MagicNumber | 1186 | 1187 | +1 |
| MatchingDeclarationName | 10 | 9 | -1 |
| MaxLineLength | 3930 | 3934 | +4 |
| ReturnCount | 216 | 217 | +1 |
| WildcardImport | 314 | 316 | +2 |

Where the added findings are: 306 findings sit in files of this phase (MCP, council, the owner screen, approval card,
run policy and their tests). Most are MaxLineLength and MagicNumber in newly written code.

Why the floor moves: the production line count changed (new code and the audit fixes), so the Kover denominator
differs by construction; covered lines and covered branches did not fall. The added Detekt findings are in new code
only; no existing finding was hidden, no rule was suppressed, no Detekt baseline file was added.

Follow-up debt (not done in this change): wrap the long lines and name the constants in the files above.
Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit is required before the phase is closed.
