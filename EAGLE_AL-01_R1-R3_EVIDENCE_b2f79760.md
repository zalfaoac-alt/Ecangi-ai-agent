# EAGLE — AL-01-R1, R2, R3 — evidence package

Frozen unified candidate: `b2f79760292da60af410fc07a3283d7e5736677d`, tree `bd95e77d01d329634ee458c3563926a2289a4f89`
Branch: `al01-r-closure`. Contains the whole of `memory-recovery` at `81ad611ab37e9e24fd6e552e03f5a5aa107e8b73`.
Repository: zalfaoac-alt/Ecangi-ai-agent. Not merged. No release. No APK published. Author's evidence, not acceptance.

## 1. Reproduction on the unchanged head 5cebee54

Run **51429281761**, branch `al01-r-repro` (tests only, never merge). 7 tests of `LearningClosureTest` failed, nothing else:

| Finding | Red test | Result on the old code |
| --- | --- | --- |
| R1 counts | `afterStopReturned...Counts`, `afterTheSwitchReturned...Counts` | file changed after Stop / Module-Off returned |
| R1 inbox | `afterStopReturned...Inbox`, `afterTheSwitchReturned...Inbox` | same |
| R2 | `whatWaitsBecauseTheCountsCannotBeSavedIsRestoredOnANewPhone` | copy reported good; new phone had 1 of 2 |
| R3 window | `theFirstObservationOfferedAgainAfterMoreThanAThousandIsNotCountedAgain` | 1052 instead of 1051 |
| R3 restore | `anObservationCountedBeforeABackupIsNotCountedAgainAfterItsRestore` | 4 instead of 3 |

GPT left open whether R3 can happen in normal use. No such path in normal use was found; the guarantee was still wrong and is corrected.

An earlier attempt, run 51428099635, had a faulty test setup for the two restore tests and is not used as evidence for them.

## 2. Correction

**R1.** `CommitGate`: sealing, writing and fsync happen first. Then permission and the one step that makes the save current run as one, under one lock: the atomic rename for files, the end of the transaction for `SqliteVault`.
- A save that has not reached that step can never take effect after Stop or Module-Off, however long storage hangs. Neither waits for it.
- A save already in that step was allowed before he stopped. The wait went down from 2 s to 250 ms. After that Stop returns and the app shows that it is not complete until the step ends. Module-Off returns false and is logged as failed.
- A refused save also removes its temporary file.

Fact on the finding: `learning_experience.json` and `learning_inbox.json` are not in `VaultRouting.ROUTED`. They are sealed files, not vault rows, and a test proves it. The gate protects the vault path as well, tested on a real SQLite vault.

**R2.** A copy now carries the counts with everything in the inbox already counted, without writing to either file. If something authorized is in no storage yet, or the inbox or counts cannot be read, no copy is made, the last good one stays and the problem is shown.

**R3.** No window. Observations are numbered in each run of the app and `CountedIds` keeps every counted one as number ranges, for good. Ids of the older form are kept one by one. The backup carries them and a restore joins them.

## 3. Tests on the candidate

| Requirement | Test |
| --- | --- |
| Barrier after storing and before taking effect; Stop and Module-Off; both files | `LearningClosureTest` (JVM), `LearningCommitDeviceTest` (Android 14, 15) |
| Same on the real EagleVault | `LearningCommitDeviceTest.nothingLandsInTheVault...` |
| Last step itself hangs: returns, not shown as complete, then resolves | `LearningPermitTest` (files and in-memory vault) |
| Refused save leaves no trace, also on a damaged vault row | `CommitGateTest` |
| Inbox kept, counts unwritable but readable, backup, lost phone, restore | `LearningClosureTest.whatWaits...` |
| In no storage: copy refused, good copy unchanged byte for byte | `LearningClosureTest.whatIsInNoStorage...` |
| Same copy restored repeatedly, on both phones | `LearningClosureTest.whatWaitsIsCountedOnceOnBothPhones...` |
| First id after more than 1000; replay after restore | `LearningClosureTest`, `CountedIdsTest` |

GPT's adversarial JVM probes (`GptRecoveryAdversarialTest`) all pass.

**Changed assertions, please review:**
- `LearningAuthorizationTest`: an observation being saved when he stops is now not counted. Expected 1, was 2. Stricter.
- `LearningPermitTest`: the old hung-write test was replaced by the two hung-last-step tests.
- `ExperienceKeeperTest`: `settle()` became `secure()`, and its test was rewritten with it.
- `LearningRestoreRowsTest`: expects the counted ids to travel in the copy.

## 4. Intermittent device failures: causes established

- `LearningAcceptanceTest` (runs 51208099171, 51422926753). The Compose test rule resumes screen work on a background thread, and an update can be lost while the dialog is first drawn. The real screen opened 400 times per emulator: empty 18 (Android 14) and 3 (Android 15) before, run 51430834713; 0 and 0 after, run 51430845134. My earlier suspicion, the memory lock, was wrong for this failure.
- `LiveWorkspaceAcceptanceTest` (run 51433098353). Same family: its stack trace shows the approval state set by a worker and drawn there.

Both screens now change what they show on the main thread. On a phone this already happens.
Other screens use the same pattern under the test rule and may still fail intermittently in tests. Not changed: out of scope.

## 5. Official gates, all on the exact SHA b2f79760

| Gate | Run | Result |
| --- | --- | --- |
| Minimal Core | 51445265617 | success |
| Quality Gate | 51445270174 | success |
| JVM | 51445275112 | success: 3396, 0 failed, 1 skipped (`realAgentAgainstTheSpecification`) |
| Android API 34 and 35 | 51445280183 | success: 180 each, 0 failed, 1 skipped each (`encryptedTransferAcrossReinstall`) |
| Encrypted memory transfer | 51445284702 | success |

| Measure | memory-recovery 81ad611a | Candidate |
| --- | --- | --- |
| Line coverage | 21081/29801 (70.7392%) | 21129/29864 (70.7507%) |
| Branch coverage | 19580/32035 (61.1206%) | 19630/32093 (61.1660%) |
| Detekt | 6680 | 6679, no rule higher |

Floor measured by run 51443923115 on the parent code; it stopped only because the denominators were those of 81ad611a.
An earlier candidate, `d438586f`, failed two gates and is superseded: a Memory Recovery file had no matching test (since added there), and the `LiveWorkspace` failure above.

Artifacts (id, name, sha256):
- 17704526287 red JUnit: 71e31c947398708d8dd5ac47acc6b6bb661b714194fde3a889465a6eca054773
- 17710736004 final JUnit: 39e963f44eab67ada235d07d87ae0b98e64389e531d199c7dd517906c8db498d
- 17711986028 Android 34 JUnit: 5db61cbcff8407348ff42a437cd71e72ced1bb06a2c74150e4ece7053da8f839
- 17712066258 Android 35 JUnit: 3d5fcf20f9c8e6cbc5304969c11813d555f82fc216a66b159cde5d95700dd5a0
- 17709959380 Kover and Detekt: d0155c958c0b7963bb2a1f9662341d29a5ccbd27ffec42c8242a5e6f10c243ad
- 17709558821 Lint: b19826763e6c3ee02bce75960166d555ce1f9506ff340bd5aefc9dd282daabce
- 17704467487 / 17705675439 screen before: 2c032252a9b05c5df955c702a40b8110fdaa3a1596187da0ecc2f6a276a2fed4 / bc082044c0aec83487f2f15561abde3a2f7d5e682cc2952e3933051e250cfb3e
- 17704951759 / 17704133221 screen after: 23750a28c3ef3bb89526e5e034217f65001c58a5b00d012a0aa752f6917a1b12 / 52a8d313886e5aceac2415b01eac7503d94b945ce348f8887dada166d45e93a1

## 6. Limits

- A rename or transaction end that storage already holds cannot be recalled. It was allowed before Stop, and it is shown as unfinished until it ends.
- An observation in no storage is lost if the app dies, or if Stop comes first. The first is shown as a failed save on the memory screen while the app runs.
- Two phones that learned separately on the same day are joined by the higher count: that day may show less than both together, never more.
- The new Stop notice was not checked on a screen by a test. Not tested on the owner's phone.
- Not in Google Drive / EAGLE MASTER: Drive is not connected here.

## 7. The merge branch already carries the old learning code

`eagle-final-premerge` moved to `e2b7a6e38d115335bec521c74ba3e77f82511c7e` (100 commits, branch `phase-integration-r2`) while this ran. Its merge `bfe9698b` brought in Learning at `e0bf221d`, the version before AL-01. It contains neither `be7abaa1`, nor `memory-recovery`, nor this candidate. So on that branch the original AL-01 race, the lost-observation path (AL-MEM-02) and the memory lock that refuses ordinary work (AL-MEM-05) are still present. It was not done from this session, and nothing was changed there.

A trial merge of this candidate into that head conflicts in one code file, `EagleOverlay.kt` (both sides add constants), and in three quality records. The combined code needs its own gates.
