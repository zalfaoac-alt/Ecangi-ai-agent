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

## Integration on top of Provider Independence (current floor)

The integration branch moved from 6c4671bb to f02b9466 and then 97366ac5 while this phase waited, so the figures above
are history. The floor in force was measured by the official gate, run 51203120790 on
d079437720c51aaa35d7495b39dcd7212469f411, which stopped only because the denominators were still those of the other phase.
3261 tests ran there, 0 failed, 1 skipped (realAgentAgainstTheSpecification).

| Measure | Floor of eagle-final-premerge | Measured |
| --- | --- | --- |
| Kover :app LINE | 19805/28394 (69.7506%) | 20227/28918 (69.9461%) |
| Kover :app BRANCH | 18611/30916 (60.1986%) | 18937/31297 (60.5074%) |
| Detekt total | 6705 | 6704 (no rule higher) |

Integer check: LINE 574325438 >= 572720990; BRANCH 585456292 >= 582468467.
detekt.xml 2d0e26cd3a90ffc6101d9c5c0582d084697262f54e39a8900cdfd98edf54f62c
reportDebug.xml 1fce1f09e7582187a0a63f836a5b4a74872c73996abc7707084effc50cb15c4a

Two causes of intermittent gate failures were established and closed in tests only, no threshold lowered:
1. InsightPorts.kt:119. Four original reports were compared: every total that was one branch lower had this line half
   covered. The retry after a lost compareAndSet ran only when unrelated work collided. It is now exercised on purpose
   by parallelCallersNeverSpendMoreOrLessThanTheBudget.
2. MemoryBackupTest.secretsTypedInAChatAreMaskedInTheBackup failed in run 51203068630 at 2026-12-23T00:01:51Z. The card
   number was masked. The test searches the whole file for 4111, and the export time in it was 1797984111xxx. The test
   now passes a fixed time.

Acceptance: Phase 14 was accepted independently by Dot at e2b72cb6018cbf269c86b622e3f7054823f0f131. The learning files
are unchanged since. GPT verified branch head, CI results and the candidate comparison on 2026-12-23 and authorized the
integration conditionally; it did not give final acceptance.

The branch then moved to e7326f86, which holds the same fixed-clock correction; that version of the test is kept.
3. PromiseActionsAcceptanceTest, Android API 35, run 51204956135 on bfebb539: "A promise contained protected data".
   The fixture wrote a random hexadecimal id into the promise text. 13 or more digits in a row look like a card number,
   and the filter refused them as it should. A simulation of 1,000,000 fixtures gives 2.1% per row. The fixture now uses
   letters only, with the same correction already written on phase11-round2-fixes. The filter is unchanged.

## AL-01: authorization at the write (on the reviewed candidate 7176d2d1)

Reproduced first on unchanged code, run 51415350415 (branch advanced-learning-al01-repro): 9 authorization tests and 2
double-count tests failed. Corrected, run 51415650459 on cc804826: 3341 tests, 0 failed, 1 skipped
(realAgentAgainstTheSpecification). Floor measured by the official gate, run 51417390371 on
ec5214ef1d3505fefff0a716f971b152be613539, which stopped only because the denominators were those of 7176d2d1. No threshold lowered, no
Detekt rule higher (a first measurement had one more EmptyElseBlock, in a test; the test was corrected, not the limit).

| Measure | Floor of 7176d2d1 | Measured |
| --- | --- | --- |
| Kover :app BRANCH | 19289/31827 (60.6058%) | 19315/31843 (60.6570%) |
| Kover :app LINE | 20757/29592 (70.1440%) | 20793/29623 (70.1921%) |
| Detekt total | 6684 | 6684 |

detekt.xml 55c3046a94e7ecca197befa0b216348dd7a5fb7c68c94ec2a099891c1995cf4e
reportDebug.xml c3cd69d768d309c6d46339192d9a9341b9d70abcf9214b51691f8b58de2a9256

Existing tests: every assertion is kept. ExperienceKeeperTest and MemoryProtectionFlowTest pass a permit, because the
internal functions they call now require one.

## AL-01-R1 to R3 on memory-recovery 81ad611a (Advanced Learning and Memory Recovery together)

Reproduced on the unchanged head 5cebee54, run 51429281761 (branch al01-r-repro): 7 tests failed. The floor is the measurement of
the official gate, run 51443923115 on ca41167d8a34e27cbe02d6927af2306df71ec5d6. It stopped only because the
denominators were those of 81ad611a. No limit lowered, no Detekt rule higher.

| Measure | Floor of 81ad611a | Measured |
| --- | --- | --- |
| Kover :app BRANCH | 19580/32035 (61.1206%) | 19630/32093 (61.1660%) |
| Kover :app LINE | 21081/29801 (70.7392%) | 21129/29864 (70.7507%) |
| Detekt total | 6680 | 6679 |

detekt.xml 13f4011a6bd13dcb6d3151bdffb1123a8143a4b1d01559f24ad2bfc7a813769a
reportDebug.xml e64c03aa11de7910fa204afc58c8af3e36d96a5a055f38f4e314be8420e25ff9

Intermittent LearningAcceptanceTest failure (runs 51208099171 and 51422926753), cause measured on the real screen: the test
rule resumes a screen's work on a background thread, and an update made there while the dialog is first drawn can be
lost. Opened 400 times per emulator: 18 and 3 empty before (run 51430834713), 0 and 0 with the state changed on the main
thread (run 51430845134). On a phone that work already runs on the main thread.
The same cause stopped LiveWorkspaceAcceptanceTest in run 51433098353 ("must be called on the main thread", from the
approval state set by a worker); the chat screen now collects the approval and live panel states on the main thread.

Tests changed, none removed without its successor: the observation being written when he stops is now not counted
(it was allowed to finish before), so LearningAuthorizationTest expects 1, not 2; LearningPermitTest checks a hung last step
in both kinds of storage; settle() became secure(), so its test did too; LearningRestoreRowsTest expects what was counted
to travel in the copy.

## AL-01 R1 to R3, supervisory audit of 2026-12-24 on b2f79760

Reproduced on the unchanged production code of b2f79760, run 51542678854 (branch al01-supervisory-repro, tests only): 4
tests failed, one for R1, one for R2, two for R3. The floor is the measurement of the official gate, run 51547339642 on
db8c0c56abc5051b34cdc7ca95d3558c89b6f486: 3426 tests, 0 failed. It stopped only because the denominators were those of
b2f79760. No limit lowered, no Detekt rule higher.

| Measure | Floor of b2f79760 | Measured |
| --- | --- | --- |
| Kover :app BRANCH | 19630/32093 (61.1660%) | 19727/32225 (61.2164%) |
| Kover :app LINE | 21129/29864 (70.7507%) | 21232/29982 (70.8158%) |
| Detekt total | 6679 | 6679 |

detekt.xml 449f93ae46cfef654109c351b1606538e91f929a5baad081d277df578ffdbc8b
reportDebug.xml 62ed34e0973517f4a498b997e7d20ef8d0382a93d306696a1d66b25af4bf8a28

No test that existed on 81ad611a or b2f79760 is gone; the two names replaced earlier (aWriteThatHangsDoesNotHoldStopForEver,
settlingBeforeABackupCountsWhatWasStoredAndNothingRevoked) are back. Assertions changed: two phones' counts of one day add
up instead of keeping the higher one, so LearningRestoreRowsTest expects 3 worked, not 2; ExperienceCodecTest checks
the same three rules on the joined records, because the function that decided them row by row is gone.

## AL-01 on the integration line (rehearsal; Kover counts PROPOSED, no owner approval claimed)

Branch integration-al01-rehearsal: eagle-final-premerge 651f0d03, Predictive Intelligence 1fee8db5 and AL-01 candidate fd65edfc
together. The Learning code of the candidate replaces the obsolete one entirely: no file under iaaa/learning differs from
fd65edfc. The counts below are new because the code is the sum of the three. They enter eagle-final-premerge only with the
owner's approval. Detekt limits, source_sha, rules, scripts and workflows are unchanged.

Measured by the official gate, run 51557566644 on 6eb3ad6755b7d17687728a7950ee762f517f4ff8: 3947 tests, 0 failed, 1 skipped. It stopped
only at the denominator check.

| Measure | Recorded for the integration line | Proposed |
| --- | --- | --- |
| Kover :app LINE | 21754/31059 (70.0409%) | 22756/32125 (70.8358%) |
| Kover :app BRANCH | 20538/33002 (62.2326%) | 21321/33935 (62.8289%) |
| Detekt total | 6703 | 6672 measured (limits stay at 6703) |

detekt.xml 2642de6120afbe6db8b8ee2389439fc8e190d60b2bbcc7902246ee2fd9786597
reportDebug.xml aa4f8390e305840b3a8523553c9b4594bc7056f201a90f0b0bb794ae0927a294

MemoryBackupSlotsMoreTest came from the integration line and was written for the backup format before MR-01. It now uses the
new envelope with every guarantee kept. One order changed: a copy sealed under another id is spared once, and gives way as soon
as a proven copy stands beside it (before, it was overwritten first).
