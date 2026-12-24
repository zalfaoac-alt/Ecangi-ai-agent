# EAGLE - memory recovery and Advanced Learning - candidate ready for integration

Status: engineering complete, five official gates green, **not merged**. Acceptance is GPT's.

- Candidate: `11011d8dd5917030cd16f61c048feafce669e336`, branch `integration-staging-memory`
- Base: `eagle-final-premerge` `c40b11acd2f586bb449cc846a369e49bba558ddc`, contained in the candidate: the merge is a fast-forward while that head stands.
- This one candidate replaces every earlier one of this phase: 7176d2d1, 81ad611a, b2f79760, fd65edfc, e478b59f, 4195a29c, c92b7e75.

## What it contains

1. MR-01 (81ad611a): recovery after key loss survives death at any step.
2. AL-01 R1, R2, R3 as ordered by the supervisory audit (fd65edfc).
3. The lost-file correction of 2026-12-24 (e9a091d5, 6a38e1cb, aaa8431e), so far only on an older base: when neither version of the learning counts, the learning inbox or the reminders opens, no copy with an empty section replaces the good one or is called good; the owner is told and decides. Reproduction by its author: branch al01-r2-damage-repro-fd65edfc.
4. The integration line up to c40b11ac, including the absolute ban on factory reset.

## Conflicts and test changes

- EagleOverlay.kt: chat button and state-driven Stop notice both kept.
- MemoryBackupSlotsMoreTest: same assertions through the current signature.
- Changed assertions of the stages themselves: engineering-rationale-mr01.md and section 4 of the fd65edfc evidence (branch al01-r2-evidence).
- Test names absent compared with both parents: oldDaysAreDroppedOnTheNextRequestAndRulingsStay (its rule was reversed by AL-MEM-04), restoreAddsWhatIsMissingAndNeverReplacesWhatIsHere (renamed in the learning line), floatingButtonsAreOffUntilTheOwnerTurnsThemOn and threeToolsAllClassifiedAndNoneAskingForSecretPermissions (already replaced by the integration line).

## Official gates, all on 11011d8dd5917030cd16f61c048feafce669e336

| Gate | Run | Result |
| --- | --- | --- |
| Minimal Core, ratchet, Lint | 51564091014 | success |
| JVM unit tests | 51564094491 | 3832 passed, 0 failed, 1 skipped |
| Quality Gate | 51564098153 | success |
| Encrypted transfer and recovery, API 34 and 35 | 51564102068 | success; all 7 kill rounds recovered on each |
| Android suite, API 34 and 35 | 51564105333 | 182 passed, 0 failed, 1 skipped on each |

Skipped as before: EagleExamTest (live model) and MemoryTransferDeviceTest (run by the transfer gate instead).
Floor: LINE 69.9582% to 70.7805%, BRANCH 61.9332% to 62.5708%, Detekt 6703 to 6671, no rule higher.

## Next stage

The predictive stage (integration-staging-predictive 1fee8db5) was merged with an earlier state of this work (preview only, run 51557632623): the only conflict was the audit record and all JVM tests passed. That preview did not contain items 3 and 4.

## Limits

- Physical phone and a real cloud account: NOT_TESTED.
- One copy holds at most 32 MB of memory text; beyond it no copy is made and the owner is told.
- Learning counts saved before this version have no content per observation; for those the higher of two phones' counts is kept.
- An observation that no storage accepts is lost if the process dies at that moment; it is never reported as saved.
- Copies already written still open with a replaced credential until the owner deletes them.
- EAGLE MASTER on Google Drive is not reachable from the author's side.
