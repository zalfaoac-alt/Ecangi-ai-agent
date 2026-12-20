# Engineering rationale: floor change for council-brake-fail-closed

Measured on code commit c2763d58 (CI run 50677440619, artifact quality-ratchet-evidence). Every number below is computed from that
artifact and from the previous floor file; none is typed by hand.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 15081/22011 (68.52%) | 15082/22012 (68.52%) |
| Kover :app BRANCH | 14356/24409 (58.81%) | 14372/24425 (58.84%) |
| Detekt total | 6299 | 6299 (+0) |

Detekt findings by rule that changed:

| Rule | Before | After | Change |
| --- | --- | --- | --- |


Where the added findings are: 244 findings sit in files of this phase (MCP, council, the owner screen, approval card,
run policy and their tests). Most are MaxLineLength and MagicNumber in newly written code.

Why the floor moves: the production line count changed (new code and the audit fixes), so the Kover denominator
differs by construction; covered lines and covered branches did not fall. The added Detekt findings are in new code
only; no existing finding was hidden, no rule was suppressed, no Detekt baseline file was added.

Follow-up debt (not done in this change): wrap the long lines and name the constants in the files above.
Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit is required before the phase is closed.
