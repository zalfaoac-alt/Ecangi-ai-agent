# Eagle Phase 10 Overnight: final evidence package for the independent auditor

Prepared 2026-12-21 (Asia/Beirut) by Claude. This is not an acceptance. Nothing was merged, released or published as an APK.

## 0. Candidate

| Item | Value |
| --- | --- |
| Branch | `phase10-overnight` |
| Final head (audit-only commit) | `bcfa885538ac7dbc1e07431eb5e9810d903198da` |
| Reviewed code head | `d16ef6cb1fb480cbde921c19855436d0fed16c32` |
| Previous frozen candidate | `8cb8d70f05985ebe41e02571ad7c4ec72a9e3da0` (code `c40340a3`) |

The changes since `8cb8d70f` were authorized by the owner on 2026-12-21 ("make all the necessary corrections").
Each commit below is followed by an audit-only commit that authorizes CI.

1. **`2ebf82ef` (Stop fix).** `OvernightModule.kt`: the Stop listener now cancels the night's tasks in the task
   store synchronously, inside `ScreenPolicy.stopAll`, so the cancellation is durable before Stop returns. It
   replaces the earlier background thread. The stop path reads no registry switch, so no registry lock is taken
   inside `stopAll`. The same commit moves `OvernightStopDeviceTest` (androidTest) onto the branch.
2. **`b28ec5bb` (branch coverage).** The first measurement of the fix lowered the branch ratio: BRANCH 14568/24685
   (59.0156%) against the floor of 14568/24681 (59.0252%), in run 50773247197. The floor was not lowered. Instead,
   the decision moved into the pure function `OvernightModule.inputsOf`, which is covered by
   `OvernightModuleTest.aStopReadsNoSwitchAndAnIncompletelyPricedDayHasNoCost`.
3. **`d16ef6cb` (floor).** The floor changed only by the measured Kover denominator, and both ratios rose. See
   `.github/quality/engineering-rationale-phase10-stop-durable.md`.

Unchanged, as the owner ordered: the roughly 10 duplicated research lines, the earlier intermittent
`AnswerLabelAcceptanceTest`, other developers' branches, and voice.

## 1. Production Stop

### 1.1 The defect found on `8cb8d70f` (now fixed)

- **Where:** `OvernightModule.kt:54-56`. The listener only started a thread, and `stopAll()` returned before the
  cancellation was written.
- **Effect:** after a Stop with an immediate re-enable, a worker tick could start one research step and one model
  request from a stopped task. A process death in that window left no durable Stop.
- **Failing test:** `OvernightStopDeviceTest.stopIsDurableBeforeAWorkerCanRunAfterAnImmediateReEnable`, run on the
  evidence branch `phase10-overnight-evidence` (`5b571728`).
  - Run 50768576513 failed on API 34 (job 156665337228) and API 35 (job 156665337625).
  - The message was: `a model request started from a task the owner had stopped expected:<0> but was:<1>`.

### 1.2 The fix (`OvernightModule.kt:53-55` at `d16ef6cb`)

```kotlin
ScreenPolicy.addStopListener { stop -> if (stop) runCatching { halt(OvernightPolicy.STOPPED) } }
```

`halt()` does two things on the thread that pressed Stop, before `stopAll()` returns:

1. It cancels the WorkManager chains.
2. It calls `OvernightRunner.stop`, which cancels every queued or running night task in `BackgroundTaskStore`.

After that, an immediate re-enable, a worker tick or a process death has nothing to revive. A step already in
flight is cancelled through `ScreenPolicy.stoppable`. A late checkpoint is refused by
`BackgroundTaskStore.complete`.

### 1.3 Device proof on the final head (Emulator UI Tests run 50776502337, head `bcfa8855`)

Two tests were run on the production module built by `ModuleRegistry.forApp`. They use a counting model provider
that fails every call on the device, so no paid request is made.

- **`stopThenImmediateReEnableNeverRevivesQueuedOrRunningWork`:** a queued task and a running task are cancelled;
  the next tick returns `Idle`; the late checkpoint and the lease reclaim are refused; the model is called 0 times.
  Every check reads fresh store instances from disk, which stands in for a restart.
- **`stopIsDurableBeforeAWorkerCanRunAfterAnImmediateReEnable`:** this is the probe that failed before the fix.
  It now passes, with 0 model requests.

| Run and job | Attempt | Result |
| --- | --- | --- |
| API 34, job 156691862289 | 1 | SUCCESS (both Stop tests passed) |
| API 34, job 156705399980 | 2 | SUCCESS |
| API 35, job 156691861865 | 1 | FAILURE |
| API 35, job 156705397722 | 2 | SUCCESS |

About the API 35 failure on attempt 1:

- 150 of 151 tests ran and 1 was skipped (the pre-existing `MemoryTransferDeviceTest` skip).
- The only failure was `ScheduleDeliveryAndroidTest.aReminderIsDeliveredByAndroidWhileThePhoneIsInDoze`. That test
  belongs to the schedule module, outside Phase 10, and its Doze timing was already a known open limit.
- Both overnight Stop tests passed on that attempt.
- The failure did not recur on attempt 2. Its root cause is **NOT VERIFIED**. The test was not touched.

A further unrelated failure occurred on intermediate head `6c46d7bd`: `DeviceChatContractsTest.emptyProviderResponseShowsErrorAndExplicitRetryThenOneAnswer`
timed out on API 35 (run 50773247998). It did not recur on the final head. Its root cause is **NOT VERIFIED**, and
the test was not touched.

### 1.4 Owner decision applied

A Stop or a module switch-off cancels the night's tasks, including ones queued but not started. They never resume
by themselves.

## 2. DeepSeek pricing (unchanged by the fix)

- **Source:** https://api-docs.deepseek.com/quick_start/pricing, retrieved 2026-12-21 (the retrieval tool's stored
  copy is dated 2026-12-20 23:00 UTC).
- **Peak hours:** 01:00-04:00 and 06:00-10:00 UTC, Monday to Friday, excluding Chinese public holidays. All other
  hours, including weekends and holidays, are off-peak at half price.
- **Prices in USD per 1M tokens (off-peak / peak):**
  - `deepseek-flash`: cache-hit input 0.003 / 0.006, cache-miss input 0.15 / 0.30, output 0.60 / 1.20.
  - `deepseek-v4-pro`: cache-hit input 0.022 / 0.044, cache-miss input 0.66 / 1.32, output 1.98 / 3.96.
- **Implementation (`SpendMeter.kt` at the final head):**
  - Lines 27-28 hold the price tables. They match.
  - Lines 34-37 hold `isPeak`. It matches.
  - Lines 41-43 hold the model-name mapping. An unknown model name is recorded as unknown, never $0 (line 83).
- **Brief:** `MorningBrief.kt:22-31` prints "Estimated DeepSeek cost: ... (estimate from token counts at DeepSeek's
  published prices; all Eagle use of DeepSeek during the night; web search and other providers not included)".
  When the cost is unknown, it prints "unknown (a reply had no price data)".
- **Inputs:** `OvernightModule.inputsOf` passes today's metered total, or `null` when any reply today had no price
  data. It is covered by the new JVM test.
- **Tests that passed:** `MorningBriefTest.theBriefSaysWhatEachTaskDidWithItsVerifiedFinding`,
  `MorningBriefTest.anUnmeteredCostIsUnknownNeverZero` and `OvernightRunnerTest.tonightsCostIsUnknownRatherThanGuessed`.
- **No billing figure is shown:** Eagle has no access to DeepSeek's billing data, and no paid API call was made.
- **Residuals (shared `SpendMeter`, outside Phase 10, not changed):**
  - Chinese holidays are not modelled. Eagle may wait when it need not, but it never treats a peak hour as
    off-peak.
  - The legacy name `deepseek-v4-flash` is recorded as unknown, which is conservative.
  - The pricing of `deepseek-chat` and `deepseek-reasoner` is **NOT VERIFIED**, because the official page does not
    list them.

## 3. Quality and test evidence

### 3.1 Official gates on the final head `bcfa8855`

- **Minimal Core run 50776502795 (job 156691853373):** SUCCESS.
  - Log output: ":app LINE 68.617806% (15345/22363), BRANCH 59.036584% (14572/24683)", "Detekt total: 6300" and
    "Quality ratchet: no regression".
  - Lint passed.
  - APK SHA-256: 82d7f3fa3b7762ebbbed4c04b1a275ce40638ec66af7933bdf00c09c63258bc7. It is an internal CI build and
    not published.
- **Quality Gate run 50776502821:** SUCCESS.
- **Emulator UI Tests run 50776502337:** API 34 SUCCESS; API 35 SUCCESS on attempt 2 (details in 1.3).

### 3.2 Artifacts

| Artifact | Run | Head | Zip SHA-256 |
| --- | --- | --- | --- |
| 17426094887 quality-ratchet-evidence (final) | 50776502795 | bcfa8855 | 065ed6c540d996881dc4e09699096b11a52926b2910ec4fc28b102d6e84069d0 |
| 17426483829 junit-reports (final) | 50776502795 | bcfa8855 | 5fcd02f84b14839eaa99e14f665079ee63cbbb557579e74d92c5c1a573aea46c |
| 17425493593 quality-ratchet-evidence (floor measurement) | 50774873170 | b0457176 (code b28ec5bb) | fa025594a19a53176128a1b7b3ef15a2e5d186098e77dde8ee4c36c8ce49f591 |
| 17420459358 quality-ratchet-evidence (previous floor) | 50761010201 | 11a8ac54 (code f2bb8d52) | 773646998dea68256e5cd5bcd094b1c2115b608d2eae8467f35e9a385505f552 |
| 17421582031 quality-ratchet-evidence (previous frozen head) | 50762445374 | 8cb8d70f | 9cfd40ac0c07a2ab63bfdf5cb7b626298cd0271c6ae1eac4a77373d2b204a456 |
| 17420978344 junit-reports (previous frozen head) | 50762445374 | 8cb8d70f | 8bb6785fa582be194bbe1a3be2869b63a425b57f2ae96f38bfde54386f11b570 |
| 17390013930 quality-ratchet-evidence (first Phase 10 floor) | 50686267703 | 8df2eff7 (code 6d16b680) | d9e229077390d585b92be8a4f2967e0d7c9286dc3173b0876fe7d784a64080db |

### 3.3 Original XML hashes and Detekt identity

| Artifact | detekt.xml SHA-256 | Kover reportDebug.xml SHA-256 |
| --- | --- | --- |
| 17390013930 | c3e88047d4e31e430784145625c9646b71cfe5e55d189295f1052ad0e1cd7822 | 3bcd25c52ba6a16e629507b3c25cd06d1daa00d8b91838b9601edd8002babc27 |
| 17420459358 | c3e88047d4e31e430784145625c9646b71cfe5e55d189295f1052ad0e1cd7822 | c8d534f93e17892557eee278e203c74267ee84a9a2580a030c666afecb1b9cff |
| 17421582031 | 41da69980d3c02ad0d159ae442071f4c5b56335e5e55447eafb294382faa1fee | c8d534f93e17892557eee278e203c74267ee84a9a2580a030c666afecb1b9cff |
| 17425493593 | 3c62e1a311de24478f76acf34da1e0f394c6f98c5c7f91fbbee524bf12db7bfd | 7fa3263f22fe636003ddd310b630cba973daf405bc1374f66171c47ca331f40d |
| 17426094887 (final) | c3e88047d4e31e430784145625c9646b71cfe5e55d189295f1052ad0e1cd7822 | 7fa3263f22fe636003ddd310b630cba973daf405bc1374f66171c47ca331f40d |

- **Same findings in all five:** the canonical Detekt hash (SHA-256 of the sorted file, line, column, rule and
  message tuples) is `d8487d4e5460422738297be88421bb2f8743106082777a99f0e7f98140262342` for every artifact above.
  All five hold the same 6300 findings with the same per-rule counts.
- **Why some raw hashes differ:** the raw bytes differ only by the order of the `<file>` elements, which Detekt
  does not fix.
- **Correction to an earlier statement:** an earlier report called the XML "byte-identical" without qualification.
  That holds for some pairs only. Identity is proven by the canonical hash.
- **No finding in Phase 10 code:** no Detekt finding sits in any file under `overnight/`.

### 3.4 Coverage (Kover :app, integer counts from the XML)

| Point | LINE | BRANCH |
| --- | --- | --- |
| Branch base floor (a454cdb2) | 15082/22012 = 68.5171% | 14372/24425 = 58.8414% |
| First Phase 10 floor (6d16b680) | 15313/22338 = 68.5513% | 14539/24655 = 58.9698% |
| Correction (f2bb8d52) = previous frozen head | 15343/22363 = 68.6089% | 14568/24681 = 59.0252% |
| First fix measurement (2ebf82ef), not adopted | 15343/22363 = 68.6089% | 14568/24685 = 59.0156% (below the floor; fixed by adding a test) |
| Final (b28ec5bb = bcfa8855) | 15345/22363 = 68.6178% | 14572/24683 = 59.0366% |

- **Ratio check:** for every adopted step, the integer comparison `covered_new × total_old ≥ covered_old ×
  total_new` holds.
- **Overnight package at the final head:** LINE 240/329, BRANCH 197/262.

### 3.5 JUnit (final artifact 17426483829)

- **All tests:** 2471 total, 0 failures, 0 errors, 1 skipped.
- **Overnight tests:** 48, all passed, 0 failed, 0 skipped.
- **The 48 tests:** the 47 tests listed in the previous package, all PASSED again, plus
  `OvernightModuleTest.aStopReadsNoSwitchAndAnIncompletelyPricedDayHasNoCost` (PASSED).
- **Classes:** MorningBriefTest (3), OvernightModuleTest (10), OvernightPolicyTest (10), OvernightRunnerTest (13),
  OvernightStoreTest (5), OvernightWorkerTest (7).

## 4. Requested verdict

ACCEPTED FOR PROGRESSION, or a blocker with file:line and a red test. Mark NOT VERIFIED where evidence is missing.
This is not a final acceptance.
