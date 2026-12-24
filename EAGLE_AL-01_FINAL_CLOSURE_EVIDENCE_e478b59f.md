# EAGLE - AL-01 final closure - evidence for GPT's integration decision (2026-12-24)

| Item | Value |
| --- | --- |
| Frozen candidate | `e478b59f3622a18e5f342d346a05862ae55da8f0`, branch `al01-r2-final`, tree `87af931592edb621c97bd65efef3c38397494f70` |
| Base | reviewed candidate `b2f79760292da60af410fc07a3283d7e5736677d` plus one R2 correction |
| Integration candidate | `e32e2683d0fd132aed44ee9a4df057188130a43e`, branch `al01-final-on-premerge`, tree `88c7d8f573bb59ee8fa4cde1287214e4d2e1cf38` |
| Its base | `eagle-final-premerge` `c40b11ac` (the head moved today from `e2b7a6e3`) |
| Not touched | `eagle-final-premerge`, `main` (`f5c88a52`). No release, no published APK. CI builds an APK artifact, as always |
| Not tested | a physical phone |

## 1. R2: b2f79760 did not satisfy it; one defect was demonstrated and corrected

**Defect.** The counts (`learning_experience.json`) and the inbox (`learning_inbox.json`) are sealed files outside the vault.
When neither the file nor its `.prev` opened, `SecureJson` set both aside and the store began empty. The next automatic
backup then recorded success, and an empty learning section replaced the last good copy. This breaks two R2 clauses:
"an unreadable required snapshot cannot be reported as complete" and "a failed backup does not destroy the previous one".

**Reproduction on unchanged production code** (tests only added):

| Run | Code | Result |
| --- | --- | --- |
| 51555258307 | `b2f79760` | 3398 tests, 2 failed: "a copy without his learning was reported as good" (counts; inbox) |
| 51555269011 | `fd65edfc` (parallel candidate, section 6) | 3428 tests, the same 2 failed |

**Correction** (production: 4 files, 30 lines added, 7 removed):

- `SecureJson.kt`: a file set aside because neither version opened is named `.damaged-<time>-lost`. Nothing is deleted.
- `EagleVault.kt` (`VaultRouting.lostFiles`): lists such losses newer than the owner's last decision.
- `MemoryBackup.snapshot()`: returns null while one is undecided, so the existing refusal applies: `MEMORY_UNREADABLE`, no
  write, last good copies kept. This covers automatic, offline and phone-transfer copies, which all use this snapshot.
- `SecureJson.recordsAwaitingOwner()`: the memory screen's existing warning now shows it, with its existing two ways out:
  restore, or start afresh. No new screen and no new text.
- `ScheduleStore.kt`: the reminders file could take the same path. It now reads through the same rule, which also lets it
  fall back to its previous good version. This is slightly wider than learning; it is included because the cause is the same.

### R2 clause by clause (all tests passed on the candidate, run 51558700440 unless stated)

| Clause | Evidence |
| --- | --- |
| Learning data at the snapshot boundary is preserved | `LearningClosureTest.anObservationCountedBeforeABackupIsNotCountedAgainAfterItsRestore` |
| Persisted pending observations are included | `LearningClosureTest.whatWaitsBecauseTheCountsCannotBeSavedIsRestoredOnANewPhone`, `.whatWaitsIsCountedOnceOnBothPhonesHoweverOftenTheCopyIsRestored` |
| Incomplete or unreadable is never complete | NEW `.lostCountsStopTheCopyUntilHeRestores`, `.aLostInboxStopsTheCopyUntilHeRestores`, `.lostRemindersStopTheCopyUntilHeRestores`; existing `.whatIsInNoStorageStopsTheCopyAndTheGoodOneStays`, `MemoryProtectionFlowTest.memoryThatCannotBeReadNeverReplacesTheGoodCopyAndIsReported` |
| A failed backup keeps the previous one | the same tests compare the last good copy byte for byte; `BackupRunTest.aPlaceThatFailsIsReportedAndItsLastGoodCopyStays`; `MemoryBackupSlotsTest.partialAndInterruptedWritesNeverTouchTheLatestGoodBackup` |
| Backups go on after his decision | NEW: after his restore (the three tests above) and `.copiesGoOnWhenHeStartsTheLostPartAfresh` |
| Recoverable damage blocks nothing | NEW `.aBrokenVersionWithAGoodOneBesideItStopsNothing` |
| Forgotten credential | `RecoveryKeyringTest.aForgottenPassphraseIsReplacedWithoutItAndNothingOldIsLost`, `MemoryProtectionFlowTest.hisWordsAreInACopyThatEveryCredentialOpensAndAForgottenPassphraseIsReplaced` |
| New device, lost key, interrupted recovery | `LostKeyInterruptionTest` (death at any step), `RecoveryKeyringTest.aNewPhoneTakesOverTheCredentialsButNeverReplacesItsOwn`, `MemoryRecoveryDeviceTest` on API 34 and 35 (run 51558707527), transfer gate 51558714531 |

## 2. Five official gates (every run first attempt, all success)

| Gate | Candidate `e478b59f` | Integration candidate `e32e2683` |
| --- | --- | --- |
| Minimal Core APK with ratchet | 51558686205 | 51560284692 |
| Quality Gate | 51558693501 | 51560291209 |
| JVM unit tests | 51558700440: 3401, 0 failed, 1 skipped | 51560297712: 3803, 0 failed, 1 skipped |
| Emulator API 34 + 35 | 51558707527: 360, 0 failed, 2 skipped | 51560304610: 360, 0 failed, 2 skipped |
| Encrypted memory transfer | 51558714531 | 51560311644 |

Skipped, as before: `EagleExamTest.realAgentAgainstTheSpecification`; `MemoryTransferDeviceTest.encryptedTransferAcrossReinstall`
(once per API). Earlier runs of this cycle: 51556654895 failed 4 tests (my wrong file name and an untested reminder
path; corrected in 64d1a434); 51557767335 and 51559185788 are the two measurement runs, which stop at the denominator.

| Quality floor | `b2f79760` | `e478b59f` | `c40b11ac` | `e32e2683` (proposed) |
| --- | --- | --- | --- | --- |
| Kover LINE | 21129/29864 (70.7507%) | 21140/29872 (70.7686%) | 21254/30381 (69.9582%) | 22159/31335 (70.7165%) |
| Kover BRANCH | 19630/32093 (61.1660%) | 19643/32097 (61.1989%) | 20093/32443 (61.9332%) | 20788/33243 (62.5335%) |
| Detekt | 6679 | 6678 | 6703 | 6672 |

No ratio and no limit was lowered, no Detekt rule is higher, no workflow or gate script changed. The integration floor
exists only on the proposal branch; it enters `eagle-final-premerge` only with the owner's approval.

## 3. Regression confirmation

- No test name of `b2f79760` is missing in `e478b59f`; five were added. No existing assertion was changed there.
- R1 protections (Stop, cancellation, permission generation, commit gate) are unchanged from `b2f79760`.

## 4. Integration compatibility

- Four conflicts: three quality records, and `EagleOverlay.kt`, where both sides added constants. Both sides were kept.
- Every line either side added since their common base `e0bf221d` is present in the merged app and docs.
- Learning and Memory Recovery production code equals the candidate; the only difference is the five lines that
  `eagle-final-premerge` added to `StoreCatalog.kt`. The old Learning code did not survive. The factory-reset ban is present.
- One test file of `eagle-final-premerge`, `MemoryBackupSlotsMoreTest`, used the backup format from before MR-01. Its
  adaptation is taken unchanged from commit `540f95bd` of the rehearsal branch. **Please review one changed expectation:**
  `aSlotSealedForAnotherSaltDoesNotCountAsACurrentBackup` now spares an unjudgeable copy once, then replaces it.
- Two old test names in `ExperienceStoreTest` are gone, replaced earlier in this cycle: `oldDaysAreDropped...` by
  `noDayIsEverDropped`, and `restoreAdds...NeverReplacesWhatIsHere` by `restoreAdds...NeverLowersACountOrChangesARulingThatIsHere`.
- Predictive Intelligence (`integration-staging-predictive` `1fee8db5`) is not included. A trial merge conflicts only in
  the three quality records; the combined result was not built or tested here.

## 5. Documented, non-blocking limitations

1. R1, deferred by the order: with several saves hanging at once, the "unfinished" notice can end before the last one. No
   unauthorized write was found; the commit gate still decides each write.
2. R3, deferred by the order: when two phones learned separately on the same day, the higher count is kept, not the sum
   (3 and 2 give 3). Identifiers and the owner's rulings are kept.
3. An observation that is in no storage when the process is killed is lost. It is never reported as saved.
4. What arrives after the snapshot boundary is in the next copy.
5. A loss set aside by an earlier version has the old file name and is not recognised as undecided.
6. While a loss is undecided, no new copy is made of anything. This is deliberate, and the memory screen says so.
7. A damaged source ledger is left out and marked `sources_unreadable` while an automatic copy still succeeds. This is the
   existing, tested design, and it is not learning data; the phone transfer refuses it.

## 6. A parallel candidate exists: one decision is needed

Another session, working from the earlier audit, produced `fd65edfc` (branch `al01-r2-closure`), also on `b2f79760`. It
resolves R1 and R3, which the closure order defers (42 files, about 1,165 lines added). It has the defect of section 1.

- `e478b59f` follows the closure order: smallest change, R1 and R3 deferred.
- `fd65edfc` goes further and still needs the section 1 correction. The production patch applies to it cleanly; that
  combination was not run.
- `integration-al01-rehearsal` (`4195a29c`) carries `fd65edfc` together with Predictive, so it has the defect too.

Only one of the two should be integrated. The author's recommendation is `e478b59f`, because it is what the order asks for.

## 7. Storage

Kept on GitHub, branch `al01-r2-final-evidence`. EAGLE MASTER was not written: Google Drive is not connected in this session.
The audit record in `.github/quality/claude-audit.json` is the author's and only lets CI run. It is not an acceptance.
