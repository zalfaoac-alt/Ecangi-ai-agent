# Engineering rationale: floor change for mcp-council-final-closure

Measured on code commit f23b2912 (CI run 50638305666, artifact quality-ratchet-evidence). Every number below is computed from that
artifact and from the previous floor file; none is typed by hand.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 14675/21542 (68.12%) | 15069/21998 (68.50%) |
| Kover :app BRANCH | 13992/23887 (58.58%) | 14348/24399 (58.81%) |
| Detekt total | 6343 | 6299 (-44) |

Detekt findings by rule that changed:

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| ComplexCondition | 92 | 91 | -1 |
| CyclomaticComplexMethod | 164 | 162 | -2 |
| MagicNumber | 1187 | 1179 | -8 |
| MaxLineLength | 3904 | 3872 | -32 |
| ReturnCount | 217 | 216 | -1 |

Where the added findings are: 244 findings sit in files of this phase (MCP, council, the owner screen, approval card,
run policy and their tests). Most are MaxLineLength and MagicNumber in newly written code.

Why the floor moves: the production line count changed (new code and the audit fixes), so the Kover denominator
differs by construction; covered lines and covered branches did not fall. The added Detekt findings are in new code
only; no existing finding was hidden, no rule was suppressed, no Detekt baseline file was added.

Follow-up debt (not done in this change): wrap the long lines and name the constants in the files above.
Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit is required before the phase is closed.
