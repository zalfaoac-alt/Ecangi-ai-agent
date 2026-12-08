# D2-AUD-07 — durable retry claim / independent review

**D2 OPEN. RELEASE NO-GO.** Documentation only. Tested source `9248e10c0ac181f5cc4ebedd3ad8a4cbcbc4fe86`, Git tree `6f369d21f1cba18b0af594b03d36b748d4792ce6`, baseline `07761eb92c532b33916bdc4be680722e2ee1a06e`. [Exact diff](https://github.com/zalfaoac-alt/Ecangi-ai-agent/compare/07761eb92c532b33916bdc4be680722e2ee1a06e...9248e10c0ac181f5cc4ebedd3ad8a4cbcbc4fe86); [implementation notes](https://github.com/zalfaoac-alt/Ecangi-ai-agent/blob/9248e10c0ac181f5cc4ebedd3ad8a4cbcbc4fe86/docs/gpt-audit/D2-AUD-07-RETRY-CLAIM.md).

The baseline planner skipped the 07:16 retry during a 07:36 replan after disk reopen and selected next week's slot. Recovery alone is unsafe without a durable claim. Local RED: 2 errors of expectation in 15 tests: original planner dropped the retry and a baseline adapter delegating to the original read allowed both check-and-use contenders; the latter is not an Android duplicate-execution reproduction. Local GREEN 15/15. Hosted tests compile the real app and pass in the Android Gradle JVM runner.

A new retry is tagged only after typed provider unavailability with no recorded tool results. Alarm and worker carry its identity; the current encrypted store consumes it before the retry path runs. Stale, early, and cancelled claims refuse without consuming; after a claim without a terminal result, the stored state is outcome-unknown and that identity cannot be reused. Newly overdue eligible retries are replanned; untagged legacy retries are not caught up.

## Original evidence
[GitHub Actions run 48144463640](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48144463640), attempt 1; [job 147754568706](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48144463640/job/147754568706); [artifact 16206578159](https://github.com/zalfaoac-alt/Ecangi-ai-agent/actions/runs/48144463640/artifacts/16206578159). Verified SHA-256 `c8610b0990c8cfff36817f9b2d53688c1dd0a6bb38f9907664e4bbd8e22fb922`, ZIP CRC, and embedded candidate/tree/run/attempt. 274 XML reports: **1,473 passed, 0 failures/errors, 1 declared live-provider skip** (`EagleExamTest.realAgentAgainstTheSpecification`). All three `D2ScheduleRetryClaimTest` cases passed:
- `overdueUnstartedRetryIsReplannedFromActualDiskButLegacyIsNotReplayed`
- `twoWorkersAndAReopenedStoreCanClaimTheSameRetryOnlyOnce`
- `wrongTokenEarlyArrivalAndCancellationCannotConsumeThePendingRetry`

## Independent review request
Audit persistence and token propagation at receiver, WorkManager and provider boundary. Confirm source/run identity and original reports, and state a scoped verdict only. Real Android WorkManager/process death, AlarmManager timing and ordinary recurring-run duplication remain unverified. A claim interrupted before any effect is not automatically replayed; it deliberately remains unknown. Do not integrate, sign, publish or release.
