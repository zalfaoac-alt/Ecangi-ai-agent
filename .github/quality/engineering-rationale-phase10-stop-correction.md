# Engineering rationale: floor change for phase10-stop-correction

Measured on code commit f2bb8d52 (CI run 50761010201, artifact quality-ratchet-evidence, id 17420459358). Every
number below is computed from that artifact's original XML and from the previous floor file; none is typed by hand.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 15313/22338 (68.55%) | 15343/22363 (68.61%) |
| Kover :app BRANCH | 14539/24655 (58.97%) | 14568/24681 (59.03%) |
| Detekt total | 6300 | 6300 (no change) |

Detekt findings by rule: none changed. The Detekt XML is byte-identical to the previous measurement
(sha256 c3e88047...), and no finding sits in an overnight file.

Why the floor moves: the correction added production lines (Stop through ScreenPolicy.stoppable, durable stop in
OvernightRunner, module Stop listener, cost label), so the Kover denominator differs by construction; the
covered-line and covered-branch ratios both rose. No finding was hidden, no rule suppressed, no Detekt baseline added.

Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit is required before the phase is closed.
