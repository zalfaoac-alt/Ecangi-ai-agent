# Engineering rationale: floor change for phase10-stop-durable

Measured on code commit b28ec5bb (CI run 50774873170, artifact quality-ratchet-evidence, id 17425493593). Every
number below is computed from that artifact's original XML and from the previous floor file; none is typed by hand.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 15343/22363 (68.6089%) | 15345/22363 (68.6178%) |
| Kover :app BRANCH | 14568/24681 (59.0252%) | 14572/24683 (59.0366%) |
| Detekt total | 6300 | 6300 (no change) |

Detekt findings by rule: none changed. The canonical finding hash (sorted file, line, column, rule, message) is
d8487d4e5460422738297be88421bb2f8743106082777a99f0e7f98140262342, the same as every Phase 10 measurement; no
finding sits in an overnight file.

Why the floor moves: the owner-authorized Stop fix (OvernightModule listener cancels synchronously; stop path reads
no registry switch) changed the branch count. The first measurement of the fix (2ebf82ef, run 50773247197) lowered
the branch ratio, so the decision was moved into the tested pure function OvernightModule.inputsOf instead of
changing the floor; both ratios now rose. No finding hidden, no rule suppressed, no Detekt baseline added.

Controls kept: per-rule counting, no suppression, the exact original checker, evidence hashes in ratchet-baseline.json.
Limitation: written by Claude, who also wrote the code; an independent audit is required before the phase is closed.
