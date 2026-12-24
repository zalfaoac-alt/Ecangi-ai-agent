# Engineering rationale: factory-reset absolute ban (Kover denominator only)

Final independent audit, 2026-12-24 (owner order 11:28 Asia/Beirut): the owner's absolute ban on a factory reset
(2026-12-13) was not enforced. Code: 108fc3f4 + 25f54282 (refusal code, approval tier, screen labels, tests).
Measured on Minimal Core run 51556509907 on head 651f0d03 (audit-only child of 25f54282);
artifact quality-ratchet-evidence 17756222720, zip sha256 e0090f2238bf8ead41f5ef0e32d16ae58b738da7039c5c4953ed3f735a815266.
detekt.xml 11e69548be76f2b722fcebccf9f73db9cddd4f1a79128f87c8f2c62f998e17ce
reportDebug.xml 816e77c69c987a20e7a14a12874761cb5a2f902efda564a6cf7c02a625b8d41d
JUnit on that run: 3663 passed, 1 skipped, 0 failed, 0 errors. The only failure was the ratchet denominator check.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 21249/30376 (69.95325%) | 21254/30381 (69.95820%) |
| Kover :app BRANCH | 20089/32438 (61.93045%) | 20093/32443 (61.93324%) |
| Detekt floor | 6703 | unchanged (measured 6698; no rule above its floor) |

Integer check new_covered x old_total >= old_covered x new_total:
LINE 645611504 >= 645565869; BRANCH 651776734 >= 651747427.
source_sha (reference provenance) kept unchanged.
