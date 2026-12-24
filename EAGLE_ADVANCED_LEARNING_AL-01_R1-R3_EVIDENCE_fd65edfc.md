# EAGLE - Advanced Learning AL-01 R1-R3 - evidence for the supervisory audit of 2026-12-24

- Candidate: `fd65edfc5278749b542a37d0ebde3ad99754c579` (branch `al01-r2-closure`), built on `b2f79760292da60af410fc07a3283d7e5736677d`
- Status: ready for GPT's independent acceptance. Not merged. `main` and `eagle-final-premerge` were not changed by this work.
- The Learning code already inside `eagle-final-premerge` (`e2b7a6e3`) is the obsolete one and is not claimed as accepted.
- Not tested on a physical phone. No release and no published APK; the official gate builds one inside CI, as before.

## 1. The findings were right: reproduced on the unchanged production code

Run 51542678854, branch `al01-supervisory-repro`, commit `991929b7295b81d2a7c6ff2239d37d35c14321e8` (b2f79760 plus tests only): 3401 tests, 4 failed.

| Finding | Failing test | Message |
| --- | --- | --- |
| R1 | `LastStepReproductionTest.aWriterThatEndedDoesNotDeclareTheNextOneSettled` | the second save is still in its last step |
| R2 | `LearningClosureTest.oneThatArrivesWhileACopyIsPreparedAndReachesNoStorageIsNeverReportedAsSaved` | reported as a good copy |
| R3 | `LearningClosureTest.whatTwoPhonesLearnedOnTheSameDayIsAllKeptInAnyOrderAndHoweverOften` | expected 5 but was 3 |
| R3 | `LearningClosureTest.aRestoreOverAPhoneThatAlreadyLearnedKeepsBothAndRepeatingItChangesNothing` | expected 5 but was 3 |

The first run of that branch (51450752420) did not compile and is not evidence. The R1 reproduction swaps the lock for one that pauses by reflection; it was never merged.

## 2. What changed

- **R1** `LastStep.kt`: every last step is its own object. Only the step that Stop is waiting for can clear the unresolved state, and it does so before it releases the lock.
- **R1, notice** `StopNotice.kt`, `StopNoticeLine.kt`, `EagleOverlay.kt`: the overlay checked once, 500 ms after Stop, and hid the text after 12 s although the text says it leaves when the save has ended. It now follows the state itself.
- **R2** `ExperienceKeeper.kt`, `BackupRun.kt`, `MemoryBackup.kt`: an observation is registered before it waits for any lock. Success is recorded only inside one closing step that first stores what is waiting and lets nothing arrive meanwhile; otherwise the result is `NOT_COMPLETE`. The same check closes the offline file and the phone transfer.
- **R3** `CountedIds.kt`, `CountedIdsCodec.kt`, `Experience.kt`, `LearningRestoreRows.kt`: each id keeps what it said (day, part of day, how each tool ended; no text). Phones are joined id by id and the counts are made from the result, so ids and counts can no longer follow different rules. The restore check computes the expected result the same way.

## 3. Tests per finding (results from the official runs in section 5)

### R1

| Test | What it asserts | Result |
| --- | --- | --- |
| `LastStepTest.aWriterThatEndedNeverDeclaresTheNextOneSettled` | A is held right after releasing the lock, B enters its last step and hangs. settle()==false, unresolved==true; A goes on; unresolved still true; false only after B ends. | passed |
| `LastStepTest.aSecondStopWaitsForItsOwnSaveAndNotForTheEarlierOne` | Stop on A (hung), A ends, B hangs, second Stop. A resuming after its unlock does not clear B. | passed |
| `LastStepTest.oneThatFailsAfterItHungIsOverToo` | A step that hangs, then throws, still ends the unresolved state. | passed |
| `LastStepTest.oneThatIsRefusedOrFailsLeavesNothingUnresolved` | A refused step never runs; a throwing one leaves nothing pending. | passed |
| `LastStepTest.whateverTheOrderCompleteMeansThatNothingMoreTakesEffect` | 200 rounds, 4 writers: after settle()==true the number of effects never changes. | passed |
| `LearningPermitTest.resumingDoesNotHideAnUnfinishedSaveAndTheNextStopTellsOfItsOwn` | Real Stop, resume, second Stop while one save hangs: unresolved stays true until it ends. | passed |
| `LearningAuthorizationTest.theOneInItsLastStepIsKeptAndTheOneInLineIsNotCountedAfterStop` | Through the real observer and store: allowed one kept, in-line one not counted (2), unresolved in between. | passed |
| `StopNoticeTest.everyStateSaysOnlyWhatIsTrue` | Plain "stopped" is not said while a save is unfinished; "not saved" and "unfinished" do not hide each other. | passed |
| `StopNoticeDeviceTest.theChatSaysItIsNotFinishedUntilItIsAndNoLonger` | Real chat bar: absent, shown after Stop, gone when the save ends. | API 34 passed, API 35 passed |
| `StopNoticeDeviceTest.overOtherAppsTheNoticeOutlivesItsUsualTimeAndEndsWithTheSave` | Notice component: still shown after 13.5 s (old limit 12 s), replaced when the save ends, hidden on resume. | API 34 passed, API 35 passed |
| `StopNoticeDeviceTest.resumingHidesItAndStoppingAgainSaysItAgain` | Resume hides it; the next Stop shows it again while the save still hangs. | API 34 passed, API 35 passed |

### R2

| Test | What it asserts | Result |
| --- | --- | --- |
| `LearningClosureTest.oneThatArrivesWhileACopyIsPreparedAndReachesNoStorageIsNeverReportedAsSaved` | Real backup; an observation arrives during preparation and no storage accepts it. Problem is NOT_COMPLETE, last-success time unchanged; after storage returns, the next copy restores 2 on a new phone. | passed |
| `LearningClosureTest.oneThatArrivesWhileACopyIsPreparedAndIsStoredIsInTheNextCopy` | Arrival that reached storage: this copy is good as of its moment; the next one carries it. | passed |
| `ExperienceKeeperTest.nothingIsReportedWhileOneIsInNoStorage` | From arrival on, the success block is not run while it is in no storage. | passed |
| `ExperienceKeeperTest.oneThatArrivesDuringTheReportIsTheNextCopysAndIsNotLost` | An arrival blocks while success is recorded, then is counted. | passed |
| `ExperienceKeeperTest.whenTheWriteIsRefusedForOneTheOthersAreStillStored` | One revoked at the last step: the authorized one goes to the sealed inbox, not only memory. | passed |
| `BackupRunTest.aCopyThatIsNotCompleteAtTheEndIsNeverRecordedAsSaved` | Success is recorded only inside the completion step. | passed |
| `LearningClosureTest.whatIsInNoStorageStopsTheCopyAndTheGoodOneStays` | Unchanged: refusal at the start keeps the last good copy byte for byte. | passed |

### R3

| Test | What it asserts | Result |
| --- | --- | --- |
| `LearningClosureTest.whatTwoPhonesLearnedOnTheSameDayIsAllKeptInAnyOrderAndHoweverOften` | 3 + 2 on one day = 5 on both phones, after three merges each way; offered again, still 5; both states equal. | passed |
| `LearningClosureTest.aRestoreOverAPhoneThatAlreadyLearnedKeepsBothAndRepeatingItChangesNothing` | Real encrypted copy restored twice over a used phone: 5 and 5; a later copy adds only its one new observation: 6. | passed |
| `LearningRestoreRowsTest.theRestoreCheckProvesTheLearningSectionAndNoticesALoss` | The restore check expects the sum (3 worked, 1 declined), a repeat restores 0 and keeps 5 rows, a loss is reported. | passed |
| `CountedIdsTest.whatTheyJoinIsWhatIsCounted` | Join is commutative and idempotent, and the count equals the number of ids. | passed |
| `CountedIdsTest.twoRecordsThatContradictEachOtherAreRefusedNotGuessed` | Same id with different content is refused. | passed |
| `CountedIdsCodecTest.countsThatDisagreeWithTheirObservationsAreRefused` | A total below what its own observations say is refused before any write. | passed |
| `CountedIdsCodecTest.aYearOfHeavyUseStaysSmall` | 18,250 observations: 600,493 bytes; nothing dropped. | passed |
| `ExperienceStoreTest.countsWithoutNamesKeepTheHigherAndNamedOnesAddUp` | Old counts without ids: higher kept (4), three new ids added: 7, repeated merges stay 7. | passed |
| `ExperienceStoreTest.whatHeForgotComesBackOnlyWithACopyHeRestores` | After "forget", re-offering counts nothing; only a copy he restores brings them back, once. | passed |

## 4. Replaced tests

Every test name of `81ad611a` and of `b2f79760` exists in the candidate. Every assertion changed since `81ad611a`:

| Test | What happened to the original guarantee | Result |
| --- | --- | --- |
| `LearningPermitTest.aWriteThatHangsDoesNotHoldStopForEver` | **Restored under its original name and assertion**; the body uses gate().commit because LearningPermit.write no longer exists. Successors aHungLastStepLeavesStopUnresolvedAndNeverHolds and theSameHoldsForARecordOfTheVault are also kept. | passed |
| `ExperienceKeeperTest.settlingBeforeABackupCountsWhatWasStoredAndNothingRevoked` | **Restored under its original name.** settle() no longer writes to the counts, so it asserts the count carried by the copy (1, revoked one absent) and that it is counted once. | passed |
| `LearningAuthorizationTest.anObservationWaitingInLineIsNotCountedAfterStop` | Kept, expects 1 instead of 2: Stop comes before the first reached its last step. The original case (allowed one kept, in-line one not, 2) is now theOneInItsLastStepIsKept... | passed |
| `LearningRestoreRowsTest.learningTravelsInTheBackupAndAnOlderBackupStillRestores` | Original equality kept for days and rulings; the ids are asserted separately. | passed |
| `LearningRestoreRowsTest.theRestoreCheckProvesTheLearningSectionAndNoticesALoss` | **Meaning changed by R3**: independent observations add up (3 worked, not 2). Rows 5 instead of 3 and 4: two counts now differ and the ids are a checked row. "A loss is reported" is kept. | passed |
| `ExperienceCodecTest.everythingWrittenReadsBackTheSame` | Three assertions on joined() now run on ExperienceState.join: 5 over 3, 5 over 3 the other way, his ruling wins. | passed |
| `ExperienceStoreTest.restoreAddsWhatIsMissingAndNeverLowersACountOrChangesARulingThatIsHere` | Unchanged from 81ad611a and passing. | passed |

## 5. Official runs, all on `fd65edfc5278749b542a37d0ebde3ad99754c579`

| Gate | Run | Result |
| --- | --- | --- |
| Minimal Core APK, with the quality ratchet | 51550332942 | success; 3426 tests, 0 failed, 1 skipped |
| JVM unit tests | 51550336908 | success; 3426 tests, 0 failed, 1 skipped |
| Quality Gate | 51550340495 | success |
| Encrypted memory transfer | 51550344552 | success |
| Emulator UI tests, API 34 and 35 | 51550348323 | success; 366 tests, 0 failed, 2 skipped (both together) |

Skipped, as before this cycle or by their own conditions: `EagleExamTest.realAgentAgainstTheSpecification`, `MemoryTransferDeviceTest.encryptedTransferAcrossReinstall`. The transfer gate leaves no test report file, so only its result is given.

Quality floor, measured by run 51547339642: Kover BRANCH 61.1660% to 61.2164%, LINE 70.7507% to 70.8158%, Detekt total 6679, unchanged, and no single rule higher. The baseline file was updated because the code grew; no limit was lowered and no workflow or gate script changed.

Earlier runs of this cycle that failed, and why:

- 51543458573 (unit, 2859848f): one new test failed; it showed that a permission was asked twice at the last step. Production code corrected in 985d288f.
- 51543462667 (emulator, 2859848f): one new test failed on API 35 because it looked before the notice's first update. Only the test was corrected.
- 51545972922 and 51547339642 (Minimal Core): 3426 tests, 0 failed; stopped only at the ratchet because the code size had changed. The first also had two over-long lines, which were shortened.

## 6. Limits, stated openly

1. Counts saved before this change have no content per id. For those the higher count is still kept, so two phones that both hold such old counts for one day can show less than their sum. Every observation from this version on adds up.
2. A copy is good as of its own moment. An observation that reached storage while the copy was being made is in the next copy, not in this one.
3. If the process is killed while an observation is in no storage at all, that observation is lost. It is never reported as saved, and the memory screen shows the storage failure.
4. When a copy ends as NOT_COMPLETE, the file already written is a valid older-moment copy; it is simply not recorded as a success.
5. The overlay notice was tested as a component on Android 14 and 15, not inside the accessibility window. The chat bar was tested as the real composable.
6. The audit record in `.github/quality/claude-audit.json` is written by the author of the change. It lets CI run and is not an acceptance.
