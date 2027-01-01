# Engineering rationale: integration baseline re-measure (final pre-merge)

Authorized by the owner, Dec 24 2026, for the integration branch only. Scope: the re-measure itself. It does not cover a merge to main, a new APK or final engineering acceptance.

## Why the gate refused
The only refusal on candidate d0e82867 was `Kover :app LINE denominator differs from the reviewed module`. The Provider Independence and Learning stages were merged into the Round 2 branch, so the number of instrumented lines and branches changed. Compilation, every unit test, Detekt and Lint were green on that run.

## Measurements
| | Before (409a56a6) | After (d0e82867) |
|---|---|---|
| LINE covered / total | 20232 / 29003 = 69.7583% | 21249 / 30376 = 69.9533% |
| BRANCH covered / total | 19152 / 31124 = 61.5345% | 20089 / 32438 = 61.9305% |
| Detekt findings | 6703 | 6699 |

Both coverage ratios rose. No Detekt rule exceeds its recorded count and no new rule appears.

## What did not change
- No limit lowered, no Detekt rule disabled or weakened, no test deleted, weakened or skipped.
- `quality_ratchet.py` was not edited. `source_sha` is unchanged.
- Per-rule Detekt counts are unchanged (none was raised).
- Only the Kover denominators, the evidence hashes and `measured_sha` in the baseline moved, together with its pin.

## Re-measure after the independent audit fix (head engineer, owner-delegated)
The audit of the Independence and Learning stages found that the direct Gmail mailbox bypassed the owner's account choices (name, work, exclusion). The fix added a few production lines, which moved the Kover denominators. The owner delegated the decision on condition that reliability is not weakened; checked on the measured run before editing: all unit tests passed, no Detekt rule is above its recorded count (6698 findings), both ratios rose.

| | Before (651f0d03) | After (c2706606) |
|---|---|---|
| LINE | 21254 / 30381 | 21255 / 30382 |
| BRANCH | 20093 / 32443 | 20095 / 32445 |

No limit lowered, no rule or test changed, `source_sha` unchanged, ratchet script untouched.
