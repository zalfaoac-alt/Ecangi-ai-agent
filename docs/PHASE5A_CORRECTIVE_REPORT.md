# Phase 5A: corrective engineering report (response to ChatGPT's independent audit)

**Author:** Claude.
**Date:** 2026-11-28.
**Branch:** `phase8-claude/diag-r`.

Per the directive, this branch is not merged into `phase8/work`. Merging waits for the owner's explicit approval.

## Baseline, backup, rollback

| Item | Value |
|---|---|
| Audited commit | `f65c12f`. It is an ancestor of the starting HEAD. |
| Starting HEAD of `phase8/work` | `53e552d` (T3 merged after the audit; no diagnostics change since `f65c12f`) |
| Rollback point | Branch `phase8-backup/5a-r0` = `53e552d`. Tags are refused by this environment's Git proxy, so a branch is used. |
| Verified backup | A `git bundle` of `phase8/work`. `git bundle verify` reports it okay. SHA-256 `6f35c59815ec6cc75ece2677a8b5b4c900f4d88d84412f4aa4c022ec4163fe8e`. It was made in Claude's workspace; the branch above is the remote copy. |
| Rollback procedure | Revert the merge commit of this branch, or reset `phase8/work` to `phase8-backup/5a-r0` with the owner's approval (never force-pushed without it). Diagnostics data lives only under `files/diag` and `eagle_diag` prefs; deleting it is harmless. |
| Final HEAD | `9ad0550` |

## Commits

| Batch | Commit | Content |
|---|---|---|
| R0 | `5923f4f`, `ecb1f71` | Holdout H01–H25 and probes S01–S03, S05 transcribed as executable tests and run against the **unchanged** code. `ecb1f71` fixes a missing parenthesis in H08 only. |
| R1–R4 | `9ad0550` | F01–F09 corrected. S04, S06, S07 added. |

## Baseline reproduced before any production change (run 46159081279)

Failed:
- **Holdout:** H03, H04, H07, H09, H10, H14, H15 (7 missed detections) and H24, H25 (2 false positives).
- **Probes:** S02, S03, S05.

Passed:
- **Holdout:** the other 16 scenarios.
- **Probes:** S01.

This is **exactly** the auditor's source-derived prediction: 13 true positives, 7 false negatives, 3 true negatives, 2 false positives. There were no differences between predicted and executed results. S04, S06 and S07 needed test seams and were written with the fix; their baselines are the auditor's code-inspection predictions.

## After correction (run 46159575505, commit `9ad0550`)

| Gate | Result |
|---|---|
| Holdout scenarios executed | 25/25 |
| Positive faults detected | 20/20 |
| Negative controls correct | 5/5 |
| Missed detections | 0 |
| False positives | 0 |
| Supplementary probes | 7/7 |
| `DiagHoldoutTest` | 32 tests, 0 failures |
| Full unit suite | 1134 tests, 0 failures, 0 errors, 1 skipped. The skip is an existing test, unrelated. |
| Quality Gate | pass |
| Android Lint | **0 errors**, 24 warnings |
| APK | run 46159575505; SHA-256 `16a27c2fdb055b50fcd63373f3ce549fe7bfdb7ce01055bd16857b21f4530857` |
| Emulator | PENDING. That workflow runs on `phase8/work` pushes, i.e. after the owner approves the merge. |

## Corrections, root cause first

**F01: completion.**
- **Root cause:** diagnostics had its own, weaker definition of a completed task.
- **Fix:** the rule now uses the engine's `StepVerifier.allDone`.

**F02: dependencies.**
- **Root cause:** the rule checked only that the prerequisite was COMPLETED.
- **Fix:** it now uses `TaskOrder.ready`: COMPLETED and proven, or COMPLETED and confirmed by the owner.
- A prerequisite that was pruned is treated as missing evidence, not as a violation.

**F03: approvals.** Every executed state (DONE, EXECUTED, PARTIAL) is checked with `ExecutionPolicy.stepHash` / `planHash` and `PER_OPERATION_VALID_MS`. Validity is measured at the step's own START time from the audit trail, not at diagnostic time.

| Result | Severity |
|---|---|
| missing | P1 |
| mismatch | P0 |
| expired | P1 |
| missing-plan | P1 |
| plan-mismatch | P0 |

An approval hash is cleared by design when a step is interrupted and the owner later confirms it happened. That case is reported as INSUFFICIENT_EVIDENCE (P4), never as a confirmed violation.

**F04: goals.** The check is now bidirectional, with two new rules:
- `goal-version-ahead`: the goal names a plan version that has no tasks. A goal with no tasks left is archived, not inconsistent.
- `goal-done-unfinished`: the goal is DONE while its current plan still has unfinished tasks.

**F05: time windows.**
- **Root cause:** a future timestamp gives a negative age, which passed the `< window` test.
- **Fix:** windows are now `(now − window, now]`, so future and rolled-back stamps never count.

**F06: legitimate documents.** The store-size rule now watches only operational data files (`.json`, `.json.prev`, `.db`, `.log`). Documents, created files, attachments, exports, caches and photos are the owner's content and are excluded.

**F07: redaction.**
- `Sanitize` now covers JSON-quoted secret keys and URL credentials.
- `IncidentStore.encode` is the single persistence boundary: every text field is sanitized there, whatever the caller did. Export sanitizes again.
- Repeated-failure keys are also sanitized inside the rule.

**F08: resolution integrity.**
- **Root cause, part 1:** a rule that threw was still counted as "evaluated", so its silence could resolve an incident.
  - **Fix:** `IntegrityRules.run` now returns `Result(evaluated, incidents)`, and a rule that throws is not in `evaluated`.
- **Root cause, part 2:** any unfamiliar build was treated as newer.
  - **Fix:** builds now carry the CI build number (`BuildConfig.BUILD_NUMBER`). Only a strictly higher number can verify a fix; unknown, local or older builds cannot.
- When a passing rule's subject (task or goal) no longer exists, the result is INSUFFICIENT_EVIDENCE, not resolved. A recurrence still reopens the incident.

**F09: resource honesty.** An unreadable usage ledger gives UNAVAILABLE with no value. Zero is reported only when the ledger was read and shows no calls. Network bytes are MEASURED only when both directions are available.

**S06.** A first self-check that has not completed 26 h after diagnostics were installed raises an incident. A fresh start does not, and overall health stays UNKNOWN until the first check.

## Fixtures changed, and why

Three earlier fixtures encoded the old, weak semantics. They were updated so that existing tests check the corrected behaviour:
- `IntegrityRulesTest` clean-state now uses a real plan hash. Before, a fake `"p"` hash passed.
- `IncidentStoreTest` builds now carry CI numbers (`v#N`), because unknown builds no longer verify fixes.
- `ResourcesTest` store names are now `.json`, because only operational stores are watched.

No holdout scenario or expected outcome was edited.

## Still pending, stated plainly

- **R6, performance.**
  - Not measured yet: CPU, PSS, startup impact, check duration and storage growth on comparable builds.
  - Zero model calls and zero network requests during routine diagnostics hold by construction: no code in `iaaa/diag` references a provider or a network client. This is not yet proven by an instrumented measurement.
- **Emulator run:** happens on merge.
- **Physical device (Realme C67, Android 15):** owner procedure below, PENDING until he performs it.
- **Detekt and LeakCanary:** approved by the owner, still not done. Detekt's Kotlin-version pin was not verified.

## Owner procedure on the phone (5 minutes)

1. Install the APK from run 46159575505.
2. Open ⚙️ → «🩺 صحة إيجل».
   - The version line must end with `#<number>`.
   - The status is «غير معروف» until the first check. That is expected.
3. Tap «افحص الآن». The status should become «سليم» or show the incidents found.
4. Tap «مشاركة التقرير» and send it to ChatGPT. The report must contain no key, password or personal text.
5. The next day, open the screen again: «آخر فحص» must be within 26 h.

## Round 2: ChatGPT's second audit (R7.1–R7.5)

**Decision received:** CONDITIONAL PASS, merge not approved.

**Commits:**
- `f2d981b`: tests only, run against the unchanged code.
- `6a0f215`: the corrections.
- This document update.

### Baseline reproduced first (run 46160811570, commit `f2d981b`)

Four tests were written before any production change and run against the unchanged code. All four **failed**, as the auditor found:
- `noStartEvidenceIsInsufficientEvidence` (R7.2)
- `anotherStepsUncertaintyDoesNotExcuseThisOne` (R7.2)
- `eachDependencyIsJudgedOnItsOwn` (R7.4)
- `escapedAndNestedSecretsAreRedacted` (R7.5)

R7.1 and R7.3 needed new seams: the ledger read outcome and the build lineage. Their tests were written with the fix.

### After correction (run 46161184618, commit `6a0f215`)

| Gate | Result |
|---|---|
| Holdout `DiagHoldoutTest` | 32/32 |
| `DiagRound2Test` | 7/7 |
| `BuildLineageTest` | 3/3 |
| `UsageLedgerReadTest` | 2/2 |
| Full suite | 1146 tests, 0 failures, 0 errors |
| Quality Gate | pass |
| Lint | 0 errors (24 warnings) |
| APK SHA-256 | `0a2ae0ba884dcaa5124341c0f99c9f8907439746312e10464708e4ea8c817b8f` |
| Lineage asset in the APK | 501 lines: the ref plus 500 commit ids |

The holdout inputs and expected outcomes are unchanged.

### What each correction does

**R7.1: usage ledger.**
- `UsageLedger.measuredDay` returns whether the day's count is complete.
- It is **not** complete when the ledger is unreadable, or when it was reset earlier the same day.
- The existing recovery is kept: a damaged file is set aside and counting restarts.
- An incomplete count is reported as UNAVAILABLE.
- The integration test uses a real truncated ledger file.

**R7.2: approval evidence.**
- Approval is now bound to the step itself. `Step.startedAt` is set at START, and `Step.ownerConfirmed` is set only when the owner confirms that an uncertain run of **that** step happened.

| Situation | Result |
|---|---|
| No start time recorded for the step | INSUFFICIENT_EVIDENCE |
| Approval timestamp later than the start | P0 |
| Approval older than the validity window at start | P1 (expired) |
| Blank approval hash, and the owner confirmed this step's uncertain run | INSUFFICIENT_EVIDENCE |
| Blank approval hash, with only another step's UNCERTAIN event in the audit | Violation (the other event no longer excuses it) |

**R7.3: build lineage.**
- The run number is no longer trusted as proof of a newer build.
- CI checks out 500 commits of history and writes the Git ref plus the last 500 commit ids into the APK. The file is not committed.
- A fix is verified only when both conditions hold:
  - the running build comes from `refs/heads/phase8/work`;
  - its history contains every build where the incident was seen.
- These never verify a fix: a downgrade, a side branch, a local build, or an unknown origin.

**R7.4: dependencies.**
- Each dependency is judged on its own.
- A pruned dependency counts as missing evidence and never hides a violation by another one.

**R7.5: redaction.**
- `Sanitize` now covers:
  - escaped (`\"`) and nested JSON credentials, including escaped quotes inside values;
  - URL credentials.
- Incidents are sanitized wherever they are produced: returned by the rules, returned by `IncidentStore.record`, stored, and exported.
- Fingerprints stay stable.

### Still open

These stay explicitly open until independently verified:
- R6 performance measurements.
- The emulator run, which happens on the `phase8/work` merge.
- Verification on the physical device.
- Detekt and LeakCanary.

The first build that can auto-verify a fix is the first `phase8/work` build after merge. Builds of this branch are side-branch builds, correctly untrusted.
