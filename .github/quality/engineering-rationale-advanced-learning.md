# Engineering rationale: Advanced Learning integration (measured Kover denominator, Detekt only tightened)

Owner order 2026-12-23 01:33 (Asia/Beirut): integrate Phase 14 at 4391958a62f657d180001de79413b3e15d3a5beb into
eagle-final-premerge (6c4671bb8e850f9f849f3eed855914b5857de284) and update the floor from verified measurements only.
No threshold lowered, no rule disabled, no exclusion, suppression or test change made for this floor.

Measured on CI run 51194086699 at 379a43127f64857b2c2477ffcfc0961db650b88c, a measurement-only branch whose tree equals
4391958a except one workflow file (.github/workflows/partial-remediation-unit-tests.yml); same Gradle init script.
Artifact phase14-measure id 17606190155, sha256:e7445069df8ba795e51a0ecd7613b87d1223657bfc2cd88fdaa608ae82656510.
detekt.xml 62420933067b2b9e8c5a7a446e7d1fab772d18c7dfc37a0ab06d558d7d130403
reportDebug.xml 411da20e602fbea3270b6a82336f20a534876d52ed6d2b0301c20725cbbed467
JUnit on 4391958a, run 51194064235: 3144 passed, 1 skipped, 0 failed.

| Measure | Previous floor | New floor |
| --- | --- | --- |
| Kover :app BRANCH | 17989/29983 (59.9973%) | 18315/30364 (60.3181%) |
| Kover :app LINE | 19201/27545 (69.7078%) | 19623/28069 (69.9099%) |
| Detekt total | 6708 | 6707 (MaxLineLength 4176 to 4175) |

Integer check new_covered x old_total >= old_covered x new_total:
BRANCH 549138645 >= 546217996; LINE 540515535 >= 538952869.
Why the denominator moved: the Advanced Learning module, its owner screen and their tests are new code.

## Correction before integration: one timing-dependent branch

The first proposed floor used 18316 covered branches from run 51194086699. The official gate, run 51198989989 on
9f18c036d2749ad9a7633875b9af523e0458d995 with the same app tree, measured 18315 and stopped. The one difference is
InsightPorts.kt:119, the retry of compareAndSet when two threads collide: covered only when a test run happens to
collide. The file and its tests are not touched by this integration. The floor therefore records the official gate's
own measurement, the lower of the two, which is above the floor of eagle-final-premerge. 3145 tests ran there, 0 failed.
Evidence for the recorded floor: artifact quality-ratchet-evidence id 17607406109,
sha256:38cccd21182e61372858a80685435f9e16a1b4799ea96bb6f7b28ae6f96c76db.
detekt.xml cc7a01574ea0ece5a9ec94cb244ece8e2f9846fe7c8cd63528c220974808e11c
reportDebug.xml a26e2ea03597942f5f19b770d37667f9384c86b0a2e963d910dceaa5d2823fc0
