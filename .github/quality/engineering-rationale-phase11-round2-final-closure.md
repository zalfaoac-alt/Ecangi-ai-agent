# Engineering rationale: Phase 11 round 2 final closure, Kover re-measure

Owner authorization: owner answer of 2026-12-23 (evening) "أوافق على التحديث", given for exactly this baseline update after the
request showed the measured numbers. Conditions kept: no Detekt rule disabled or weakened, no coverage floor lowered, no test
deleted, weakened or skipped, `source_sha` unchanged, no future increase of any limit.

Code: branch phase11-round2-fixes, reviewed code 35933f30bb0c7c3a22742400fceeaa32e6e04fbb.
Measured on CI run 51412773271 (Minimal Core), head 409a56a61008885bad4e942c84c5691c275b91ef, an audit-only child of that
code. The run compiled and passed every unit test; it failed only at the ratchet denominator check.
detekt.xml 45313d2a5553f662c102360abec79fca57c35ceff0a3e28b45f23e04a5002962
reportDebug.xml ee51276a9a23a7e182a90d25b07f00feb93d13aae41eea78850d58f9b5f076dd

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app LINE | 19764/28337 (69.7463%) | 20232/29003 (69.7583%) |
| Kover :app BRANCH | 18634/30582 (60.9313%) | 19152/31124 (61.5345%) |
| Detekt total | 6703 | 6703 (every rule count unchanged) |

Integer check new_covered x old_total >= old_covered x new_total: LINE 20232x28337 >= 19764x29003; BRANCH 19152x30582 >= 18634x31124.
Why the denominator moved: this closure adds real streaming, the manual night override, camera capture and printing, the
linked-accounts rules and screen, one approval per mailbox read, strict-local mode and chart blocks. The first measurement
of that code put LINE at 69.57%, below the floor, so tests for pure logic elsewhere in the app (tool failure mapping,
live-tool receipt classification, MCP schema limits, process-exit reasons, insight reasoner failures) were added until both
ratios were above the previous floor. No test was removed or weakened.
