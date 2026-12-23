# EAGLE — Memory Protection & Recovery — MR-01 evidence package

Frozen candidate: `81ad611ab37e9e24fd6e552e03f5a5aa107e8b73`, tree `574db00fcd02af19a35c6c41719c8cfa6f471782`
Branch: `memory-recovery`. Base: the reviewed `7176d2d19982ed494405b96fbb8d95aadefd2e38`.
`eagle-final-premerge` (`e7326f86`) and `main` (`f5c88a52`) were not touched. No APK published.
Author's evidence, not acceptance. The verdict is GPT's. Design: `docs/MEMORY_RECOVERY.md`.

## 1. Verdict on MR-01: CONFIRMED on 7176d2d1, corrected

Red run **51417253590**, branch `memory-recovery-mr01-repro` (tests only, never merge): 3341 tests, 19 failed.

| Defect on 7176d2d1 | Red test |
| --- | --- |
| Repeating an interrupted preparation erased the kept keyring of the lost key | `preparingAgainAfterAnInterruptionKeepsTheKeyringOfTheLostKey` |
| A second loss replaced what the first one kept | `aSecondLossDoesNotReplaceWhatTheFirstOneKept` |
| The passphrase key of earlier versions was deleted, not set aside | `thePassphraseKeyOfEarlierVersionsIsKeptAsideToo` |
| A file coming back under the same name overwrote the kept one | `aFileThatComesBackUnderTheSameNameNeverReplacesTheOneAlreadyKept` |
| The radar state (any sealed store outside the memory databases) stayed behind, unreadable for good | `everyStoreSealedWithTheLostKeyIsSetAsideNotOnlyTheDatabases` |
| An uncommitted mark of an older restore blocked the new memory | `anUncommittedRestoreMarkDoesNotBlockTheNewMemory` |
| 13 further defects from GPT's own audit branch (`cfe4c314`, runs 51409575712 and 51406594427) | `GptRecoveryAdversarialTest` |

The order says all five gates of 7176d2d passed. That is right, but GPT's own tests on the same code failed in 13 JVM cases and
one Android case. They were not named in the order. All are closed here and run in the official suites.

## 2. Correction

- `LostKeyJournal`: every step is written to disk before it is taken. At the next start `VaultInstaller.install` finishes an
  interrupted preparation into the same folder before any store is opened.
- From the first step until a restore was verified: "a restore is unfinished", no automatic, offline or transfer copy is
  written, and protection is not called active.
- `prepare` accepts only an encrypted backup that the typed credential opens.
- Replacing a credential changes the backup key and the file names. The later of two copies is told by an authenticated write
  number, not by the clock. A backup is refused if the restore could not read it.
- One place chosen twice is one copy. An unknown document app is not called "outside the phone".

## 3. Order items

| Item | Evidence |
| --- | --- |
| 1 Inspection | Sections 1 and 2 |
| 2, 3 Interruptions and restart | JVM: `LostKeyInterruptionTest` dies at **every** step of preparation and at all 9 steps of the restore, and once more while finishing. Android: section 4 |
| 4 No discarded record, overwritten copy or false success | After each death: every sealed file compared by content (JVM bytes, Android SHA-256), all in one folder; copies unchanged; status `RESTORE_PENDING` |
| 5 Records against the backup | Canonical comparison before and after. JVM: conversations, facts, summaries, projects, explicit notes with trash and deletions, usage, sources, decisions, learning. Android: the same without sources and decisions |
| 6 Application lock | Phase `same` after setting, changing and removing the phone's lock |
| 7 Independent credential, reinstall, lost key | Phase `restore`: app uninstalled, only the offline file and recovery code 2. Rounds of section 4: recovery code 1 |
| 8 Automatic backups resume | `recovered`: a new copy is written, opens with code 2, no problem recorded |
| 9 No false "protected" | `RecoveryReadinessTest`, `BackupDistanceTest`, `BackupLedgerTest`, `GptRecoveryIndependenceDeviceTest`, `recovered` |

## 4. Exact interruption points on Android 14 and 15 (SIGKILL by the process itself, real Android Keystore)

| Round | Killed while preparing | Then killed while restoring |
| --- | --- | --- |
| 1 | after the first memory file moved | after facts |
| 2 | after the first store outside the vault moved | after conversations |
| 3 | after the first database file moved | after explicit notes |
| 4 | before the keyring is set aside | after ledgers and settings |
| 5 | before the key is replaced | all stages applied, not verified |
| 6 | old key's mark gone, before the journal moves on | verified, not committed |
| 7 | the same | committed, credentials not yet taken over |

Run 51440465824: 7 of 7 rounds recovered on each version, 14 deaths each. The script counts the rounds: an earlier run of mine
(51420505466) passed with one round only, because `adb` swallowed the list. That run is not evidence.

## 5. Official gates on the exact frozen SHA

| Gate | Run | Result |
| --- | --- | --- |
| Minimal Core | 51440449049 | success |
| JVM unit tests | 51440455517 | success: 3378, 0 failed, 1 skipped (`realAgentAgainstTheSpecification`) |
| Quality Gate | 51440460810 | success |
| Encrypted memory transfer and recovery | 51440465824 | success, API 34 and 35 |
| Android suite | 51440471960 | success: 178 each on API 34 and 35, 0 failed, 1 skipped each (`encryptedTransferAcrossReinstall`, which the run above executes) |

| Measure | 7176d2d1 | 81ad611a floor |
| --- | --- | --- |
| Lines | 20757/29592 (70.1440%) | 21081/29801 (70.7392%) |
| Branches | 19289/31827 (60.6058%) | 19580/32035 (61.1206%) |
| Detekt | 6684 | 6680, no rule higher |

Artifacts (id, name, sha256):
- 17709235175 JVM JUnit: 2e86284ce5e73422be794a17c64745db035d9ac29f65788c07457bce7014b0de
- 17710042049 Android 14 JUnit: 41e69a24c877ed3bf4065c472fc8e413972e7266456465c9c6fccf180ef0f286
- 17709846358 Android 15 JUnit: 8446d309162e07e1c387f065eaf339813d85cce6c76813ec7983be9e327f6bb8
- 17707467765 Kover and Detekt: 105a64d400299e0042e1b8c54be2d605dd99d62209e09aa447639e4e889b1347
- 17709501743 Minimal Core JUnit: bde8252c223a8e51676502ad659582fac86900a1a88ae9448b420811dd143cea
- 17708828000 Lint: b5db612a5d90753b8178859dad924a0e245a7af061b1728d68a2acc4e2cc6c27

## 6. For GPT to judge

1. **Advanced Learning AL-01 is inside this candidate**, as reconciled by its own session in `e5f34c02`. My first `settle()` would
   have reopened AL-01; the reconciled one keeps its permit. AL-01 (`be7abaa1`) still needs GPT's own verdict.
2. **A failure outside MR-01 was found and closed.** `LearningAcceptanceTest` failed once on Android 15 (run 51422926753). Under
   the Compose test dispatcher the screen's state was written from a worker thread and lost: 7 of 260 repetitions (run 51430335587). With updates forced onto
   the main thread: 0 of 260 (run 51434608942). Branch `memory-recovery-tap-diagnosis` is never to be merged.
3. **Existing assertions were changed** where GPT's findings require the opposite. Each is listed in
   `.github/quality/engineering-rationale-mr01.md`. GPT's assertions are unchanged; imports and long lines were reformatted.
4. The layout of EGB2 changed (write number in the header). EGB2 files written by earlier builds of this branch no longer open.
   EGB1 files still do. No build with EGB2 was handed to the owner by this work.

## 7. Limits

- Radar state, added MCP servers, app sessions and background tasks are not in the backup. After a lost key they are kept
  aside and start empty.
- While a restore is awaited, new memory stays on the phone without a backup. The screen says so.
- On a new phone, replacing a credential changes the backup key only after the remaining ones were typed once.
- A learning day known to both sides keeps the higher of each count; equal work on two phones is not added up.
- Files already written still open with a replaced credential until the owner deletes them.

## 8. Physical phone: NOT_TESTED

1. Create both recovery codes, type them back, choose a folder and cloud files; "Protected" appears only then.
2. A real cloud app (Drive): both files update.
3. Change the phone's lock: memory stays.
4. Reinstall and restore from the offline file with code 2.
5. Switch the phone off during a restore, start again, choose the same file.

A key loss caused by Android itself cannot be provoked safely on his phone; emulator evidence only.
This package was not saved to Google Drive / EAGLE MASTER.
