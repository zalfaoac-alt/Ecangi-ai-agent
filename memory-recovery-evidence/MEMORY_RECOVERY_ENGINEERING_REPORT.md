# Eagle: automatic memory and secure recovery. Engineering report

Status: engineering complete, **not accepted and not integrated**. Independent acceptance by Dot and GPT is pending.

- Candidate: branch `memory-recovery`, `7176d2d19982ed494405b96fbb8d95aadefd2e38`
- Base: `integration-staging-learning` @ `e0bf221d30df06e9c6edd2998d922d3449037154` (the audited candidate), which contains
  `eagle-final-premerge` @ `e7326f8672ca6165475993f04bb92f048f6f2f56`. Both heads were unchanged when this was written.
- Diff: 84 files, +3621 / -169, `full-corrective.diff`
- Architecture: `MEMORY_RECOVERY.md`. Owner steps, no secrets: `MEMORY_RECOVERY_OWNER_AR.md`

## Findings

| Finding | Reproduced on e0bf221d | Correction |
| --- | --- | --- |
| AL-MEM-01 | behaviour | EGB2: one random key, wrapped separately under a passphrase and two recovery codes |
| AL-MEM-02 | behaviour | ExperienceInbox and ExperienceKeeper: kept sealed, counted once later, failure shown |
| AL-MEM-03 | source check | BackupWorker every 12 h, status per place, alert after two days, every refusal recorded |
| AL-MEM-04 | behaviour | No learning day is dropped |
| AL-MEM-05 | behaviour | MemoryRestoreAccess: changes queue, only a restore is exclusive |
| AL-MEM-06 | source check | LostKeyRecovery: opens a copy first, sets the old files aside, then restores |

Reproduction: branch `memory-recovery-repro` @ `8e1b2cc869d8b1a9798b6f64f361c215d77ce251`, run 51321747130: 6 failed, 3261 passed.
"Source check" means the test proves the mechanism was absent from the source; it does not run the missing behaviour.

## Application password and backup passphrase

They are separate. Eagle has no application password: its lock is the phone's own. Device phases set, changed and removed the phone
lock with memory intact. The backup passphrase was replaced without the old one, with the same backup key and records.

## Official gates on the exact candidate

| Gate | Run | Result |
| --- | --- | --- |
| Minimal Core, ratchet, Lint | 51325892373 | success |
| JVM unit tests | 51325896565 | 3319 passed, 1 skipped |
| Quality Gate | 51325900659 | success |
| Encrypted memory transfer and recovery, API 34 and 35 | 51325904599 | 17 of 17 checked phases on each |
| Android suite, API 34 and 35 | 51325908852 | 175 passed, 1 skipped on each |

The skipped tests were skipped before this cycle: the live-model specification test (JVM) and the host-driven transfer test,
which the memory transfer gate runs. Floor: LINE 69.9461% to 70.1440%, BRANCH 60.5074% to 60.6058%, Detekt 6704 to 6684.

## What this does not prove

- No physical phone was used. Reinstall, key loss, kills and lock changes ran on Google emulators with synthetic records.
- No real cloud account was used. Folder and cloud copies ran through Android's resolver against a test provider.
- "Replacement phone" is represented by uninstalling (key, settings and data gone) and restoring from the offline file.
- One backup holds at most 32 MB of memory text; beyond it no new copy is made and the owner is told.
- A copy made before a credential was replaced still opens with the old credential.
- If all three credentials and the phone's memory key are lost, nobody can open the copies.

## Governance

No merge into main or eagle-final-premerge, no APK publication, no destructive reset, no lowered threshold, no new skipped test.
EAGLE MASTER on Google Drive is not reachable from the author's side; this package is meant to be filed there.
