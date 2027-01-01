# Engineering rationale: Dynamic Tool Orchestration integration (Kover denominator only)

Owner order 2026-12-22 "FINAL ACCEPTANCE & INTEGRATION HANDOFF", step 6: Kover re-measurement on the integrated candidate,
with no unauthorized baseline change. Only the measured denominator moves; both ratios rise. No Detekt limit was raised,
no rule disabled, no test deleted or weakened.

Code: ab65425a (merge of the accepted a3f6bbfd into 9fd95ada). The later merge of f9ed81bf changes .github/quality only;
the app/ tree is identical to the measured one.
Measured on CI run 51135632929 (Minimal Core, branch integration-staging-orchestration), head ac0498b3f0cda519fb3eda0f4e8a3970c78445ea,
an audit-only child of ab65425a. That run failed only at the ratchet denominator check.
detekt.xml 36b53170e3eec9edd7445f94375704f391a1f64a3863fe95344cf16f6188091b
reportDebug.xml 78a3d6dd6d4cd9fa202552dd6bb7ee7c546fd910aac2b1b06454f98933fa78a9
JUnit on that run: 3080 cases, 0 failed, 0 errors, 1 skipped.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 18582/26942 (68.9704%) | 19201/27545 (69.7078%) |
| Kover :app BRANCH | 17350/29325 (59.1645%) | 17989/29983 (59.9973%) |
| Detekt NestedBlockDepth | 33 | 32 (tightened) |
| Detekt total | 6709 | 6708 |

Integer check new_covered x old_total >= old_covered x new_total: LINE 517313342 >= 511841190; BRANCH 527527425 >= 520205050.
Why the denominator moved: the phase adds new production files with their own tests.
