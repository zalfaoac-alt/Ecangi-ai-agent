# Engineering rationale: Phase 10 owner-policy correction (Kover denominator only)

Owner orders 2026-12-22 19:57 and 20:03 (Asia/Beirut): restore "no set budget = no cap, metered"; standing authorization
queues new night work without repeated foreground plan approval; any floor change only by the measured denominator,
with ratios not lower. No Detekt limit changed; no rule disabled; no test deleted or weakened.

Code: 33580eab (budget policy), 07c5ed45 (standing authorization), d65c18ac (tests).
Measured on CI run 51133873765 (Minimal Core) on head 9fd95ada783ff61d7dfed7edda051e9a68238e56 (audit-only child of d65c18aca5a47b6fcc7b63d3dd2ef65a72cbfda3);
artifact quality-ratchet-evidence id 17580770017, zip sha256 463d5fa853accd3b284bd164fa5f10c0e2a8aeccac7a38c126ecdae19a4dd8c2.
detekt.xml 4f220eff98bce86238be38e56bad94871557a9c947aedb2ad448e8d47b1cfdd1
reportDebug.xml ea70f6ffa4213cd16d0796b72442ebe27df820df5cfa2c4c8e5320abdc823ec1
JUnit on that run: 2966 passed, 1 skipped, 0 failed, 0 errors. The only failure was the ratchet denominator check.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 18584/26946 (68.9676%) | 18582/26942 (68.9704%) |
| Kover :app BRANCH | 17344/29331 (59.1320%) | 17350/29325 (59.1645%) |
| Detekt total | 6709 | 6709 (no rule changed) |

Integer check new_covered x old_total >= old_covered x new_total:
LINE 500710572 >= 500690128; BRANCH 508892850 >= 508612800.
Why the denominator moved: the foreground plan-approval path for new tasks was removed (fewer lines and branches).
