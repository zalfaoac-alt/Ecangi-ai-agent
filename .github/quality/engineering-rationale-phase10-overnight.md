# Engineering rationale: floor change for phase10-overnight

Measured on code commit 6d16b680 (CI run 50686267703, artifact quality-ratchet-evidence, id 17390013930). Every
number below is computed from that artifact's original XML and from the previous floor file on this branch; none is
typed by hand.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 15082/22012 (68.52%) | 15313/22338 (68.55%) |
| Kover :app BRANCH | 14372/24425 (58.84%) | 14539/24655 (58.97%) |
| Detekt total | 6299 | 6300 (+1) |

Detekt findings by rule that changed:

| Rule | Before | After | Change |
| --- | --- | --- | --- |
| MaxLineLength | 3872 | 3873 | +1 |

Where the added finding is: not in phase 10. This branch starts at a454cdb2 (council/MCP batch 18), whose floor file
predates the council brake batch. The same MaxLineLength 3873 was measured on 50c6fd53 (CI run 50682520613) and is
recorded in engineering-rationale-council-brake-atomic-record.md on mcp-audit-fixes. On the first phase 10 run
(b36c2daa, CI run 50685223868) the only finding in phase 10 files was one LongParameterList in a test helper; it was
removed, so the overnight files, their tests and the three edited shared files add no Detekt finding.

Why the floor moves: the production line count changed (new overnight module), so the Kover denominator differs by
construction; the covered-line and covered-branch ratios both rose. No existing finding was hidden, no rule was
suppressed, no Detekt baseline file was added.

Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit is required before the phase is closed.
