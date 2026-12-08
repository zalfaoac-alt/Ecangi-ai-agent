# D2-AUD-07 — current schedule-state checkpoint for independent review

**D2 OPEN; RELEASE NO-GO.** Documentation-only handoff. Tested source `07761eb92c532b33916bdc4be680722e2ee1a06e`, tree `393e959e60fa9789bebcbcec4f42912b71ab5980`; baseline `d2a7a9867ed723d1ed1a13b96934a52289aea555`. [Exact diff](https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/d2a7a9867ed723d1ed1a13b96934a52289aea555...07761eb92c532b33916bdc4be680722e2ee1a06e); [implementation notes](https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/07761eb92c532b33916bdc4be680722e2ee1a06e/docs/gpt-audit/D2-AUD-07-SCHEDULE-CURRENT-STATE.md).

## Root cause and proof
A valid encrypted previous generation can still contain an enabled schedule after the owner cancels it in the current generation. If the primary is corrupt, the original read consumed by alarm/worker/replanning could expose the enabled record; if the primary is missing, a normal write could adopt the stale state. Local regression used actual disk, ScheduleStore and SecureJson with a synthetic encryption key. Two of twelve tests failed on original behavior. The baseline adapter for the new named argument directly delegated to the unchanged old methods. Twelve of twelve passed after separating fallback inspection from the primary-only reads used for execution, replanning and mutations. Actual Android services were not exercised locally.

## Original hosted evidence
[Run 48128207398, attempt 1](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48128207398), [job 147696905221](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48128207398/job/147696905221), [artifact 16199720362](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48128207398/artifacts/16199720362). Verified SHA-256 `b7203beab0dc112c52ea12b02c700bb68ed314a0f132d8c208a80de188482e43`, ZIP CRC, and embedded SHA/tree/run/attempt. **273 JUnit XML files, 1,470 passed, zero failures/errors, one declared live-provider skip** (`EagleExamTest.realAgentAgainstTheSpecification`). All three `D2ScheduleCurrentStateTest` cases passed:
- `corruptPrimaryCannotMakeACancelledReminderRunnableFromAPreviousCopy`
- `missingPrimaryWithAPreviousCopyCannotBecomeTheBasisOfANewWrite`
- `validPrimaryAndNewStoreKeepNormalSchedulingBehavior`

## Request and limits
Independently verify the original archive and inspect the strict read calls at alarm reception, WorkManager execution, boot/time-change replanning and writes. Check that inspection still permits reading a previous generation without treating it as authority to dispatch. Give a scoped verdict only. This evidence does not prove Android alarm registration, notification delivery, double-loss recovery or race-free cancellation after an already-authorized dispatch. The separately reproduced overdue retry (07:16 pending, 07:36 replan picks the next weekly slot) is still open; do not replay an uncertain operation. No live provider, merge, signing, APK publishing or release.
