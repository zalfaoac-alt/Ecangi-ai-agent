# D2-AUD-01 — Original goal integrity (controlled checkpoint)

- Baseline: `b369f320231e76e5e7bc122dbef8e30c5c3c48f9`, tree `07cd8e8e7697ad8b40d95c6dc2edf04fb69e037e`; independently accepted for the earlier arithmetic JVM slice only. Keep existing SHA and evidence `48113750700 / 147645465475 / 16192770419`.
- The working branch is `fix/d2-arithmetic-evidence-dot`. No merge, release, APK publication, signing change, live provider, or D1/D5/C5 branch changes.

## Trace and negative control

1. `ExecutionModule.kt:50–58`: for a standalone task, original owner words are saved separately from the model plan. `TaskPlanner.check` only validates plan shape, offered tool and arguments as an object, not whether the planned operation satisfies the owner words.
2. `ExecutionModule.kt:69–87`: grouped plans use `GoalPlanner.check`, which calls `TaskPlanner.check` for each task. `GoalStore.status` already returns `REVIEW`, not `DONE` automatically. `GoalStore.confirm` remains the explicit, version-bound owner decision.
3. `TaskRunner.kt:69`: `StepVerifier` receives the dispatched plan arguments. On the accepted baseline the real native arithmetic tool correctly returns **38** for the incorrectly planned **17 + 21** when the owner's request was **17 × 21**. The step validation is correct for addition, not proof of the product 357.
4. `TaskRunner.kt:192–196` on baseline: standalone tasks whose steps were all verified could not use the existing confirmation action. `LongTasksPanel.kt:280` hid the action for the same reason. The home badge said “verified” without qualifying it as step evidence. The stored result therefore lacked a separate owner review path for the original task objective. Audit event `VERIFIED` proved only the steps.
5. RED on the baseline Kotlin/JVM harness: one failure in 72 tests, `D2OriginalGoalReceiptTest.correctReceiptForTheWrongPlanStillRequiresOwnerReview`; exact mismatch used the actual arithmetic tool and reopened the task store. The grouped-goal control did not transition automatically to DONE.

## Remediation and review boundary

- Keep execution and step verification truth intact. A correctly computed sum is not mislabeled as an incorrect sum, and is never promoted automatically to fulfillment of the original request. Mark the home badge specifically as **steps verified** in English, Arabic and French. Generated task reports explicitly distinguish evidence for steps from goal confirmation by the owner.
- Reuse the existing exact-snapshot owner-confirmation path for completed standalone tasks even when all planned steps passed, when the original request is available. The panel shows the saved request alongside the plan when different; it does not export that request in the report or notify any external recipient. The existing path for unverified results is preserved; grouped goals still require their own explicit review. Stale snapshots and repeated confirmations are rejected. Neither the planner nor the app asserts semantic equivalence for arbitrary natural language.
- Tests: `D2OriginalGoalReceiptTest.correctReceiptForTheWrongPlanStillRequiresOwnerReview` and `largerGoalIsNotAutomaticallyDoneEvenWithAValidWrongPlanReceipt`. Local Kotlin/JVM scope invokes production planners, store, runner, verifier and tool; no real Android activity, notifications or live provider in this harness. Do not use it as Android acceptance. AUD-02 intra-task dependencies, AUD-04 crash/dispatch, AUD-05 receipt coordination, AUD-06 numerical boundaries, and AUD-07 scheduling remain separate work.

## AUD-03 C5 conflict, do not merge

Accepted C5 SHA `3faa3d70f7c238daa3af88d6d70392ab85e49e3a` emits `operation`, `a`, `b`, and `result` from `ArithmeticNativeTool.kt`. D2 SHA `b369f32` emits only `result` and independently recomputes expected output using the stored input. These are not interchangeable: preserve full evidence from C5 **and** D2's recomputation and argument binding at a separately authorized integration checkpoint. Review the shared `ArithmeticNativeTool.kt` and `StepVerifier.kt` explicitly against both parents; use a contract test with wrong operation/operands and matching/result mismatches. No cross-branch integration run or conflict resolution is claimed. Do not replace the C5 producer with the shorter D2 envelope.

**D2 remains open; Release NO-GO.**

