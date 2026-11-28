# Phase 5A: Self-Diagnostics, Results

Built by Claude on 2026-11-28, on branch `phase8-claude/diag`, from baseline `b8328bf`. The design is in [codex/PHASE5A_DIAGNOSTICS.md](codex/PHASE5A_DIAGNOSTICS.md).

**Status words used below**
- IMPLEMENTED: the code exists.
- TESTED: unit tests pass in CI.
- VERIFIED: checked independently.
- PENDING: not done yet, with the reason given.

## What was built

| Module | Files | Status |
|---|---|---|
| Capture: crash handler, Android exit history, start check | `iaaa/diag/Diagnostics.kt`, `ExitHistory.kt` | IMPLEMENTED, TESTED |
| Integrity rules | `iaaa/diag/IntegrityRules.kt` | IMPLEMENTED, TESTED |
| Incidents: fingerprint, dedup, severity, lifecycle, cap | `iaaa/diag/Incident.kt`, `IncidentStore.kt` | IMPLEMENTED, TESTED |
| Sanitizing | `iaaa/diag/Sanitize.kt` | IMPLEMENTED, TESTED |
| Report and export, health screen | `iaaa/diag/HealthReport.kt`, `cleanv2/components/HealthDialog.kt` (⚙️ → «🩺 صحة إيجل») | IMPLEMENTED, TESTED (logic) |
| Daily self-check and heartbeat | `iaaa/diag/DiagnosticsWorker.kt` (existing WorkManager) | IMPLEMENTED |
| Resources and quota view | `iaaa/diag/Resources.kt` (reuses `UsageLedger`) | IMPLEMENTED, TESTED (logic) |
| Build identity | `BuildConfig.GIT_SHA` (owner-approved edit of `app/build.gradle.kts`) | IMPLEMENTED |
| CI | APK SHA-256 in the run summary; Android Lint report | IMPLEMENTED |

**Integrity rules, one per check**
- `stale-running`
- `completed-with-open-steps`
- `done-without-proof`
- `dependency-violation`
- `approval-evidence`
- `retry-loop`
- `unknown-outcome-left`
- `goal-record-behind`
- `repeated-failure`
- `checks-stale`

**Incident lifecycle:** DETECTED → VERIFICATION_PENDING → VERIFIED_RESOLVED or REOPENED.

**Reuse and quota rules**
- No production dependency, permission or network host was added.
- Routine monitoring makes **zero** model calls. No code path in `iaaa/diag` reaches a provider.
- Nothing is sent anywhere. A report leaves the phone only through the Share button he taps.

## Acceptance items (directive §12)

1. **Repository audit:** done, in `codex/PHASE5A_DIAGNOSTICS.md` §1.
2. **Technology evaluation matrix:** done, in §2.
3. **Dependency and license audit:** done. Nothing new in the APK. All candidates are Apache-2.0 or platform APIs.
4. **ADR:** done, in §3.
5. **Baseline SHA:** `b8328bf`.
6. **Commits:** `851c107` and the commits after it on `phase8-claude/diag`.
7. **Unit tests:** run 46151730163 passed 1074 tests with 0 failures. Six of the test classes are new diagnostics tests.
8. **Integration tests:** the emulator suite passed on `3bfe697`, with the diagnostics included.
9. **Fault injection:** see the map below.
10. **Independent holdout:** PENDING. To keep it independent, ChatGPT should write the holdout faults, not the author of the rules.
11. **Regression:** the full existing suite passes.
12. **Security and privacy:** `Sanitize` is tested against keys, bearer tokens, card numbers, passwords, e-mails and URL queries. No contents are stored.
13. **Performance benchmark:** PENDING. Sampling exists (PSS, CPU time). A before/after measurement on the emulator is still needed.
14. **Quality Gate:** passed.
15. **Emulator:** passed on `3bfe697`.
16. **APK:** run 46153232270 on `phase8/work`.
17. **APK SHA-256:** `ec1821c812af37977b418d1f30102b56015f43b624adcbbadf2872b33fa90116` (commit `587d7aa`).
18. **Known limits:**
    - Nothing runs after a Force Stop.
    - A crash before `Diagnostics.install` is not captured.
    - ANR and low-memory reasons need Android 11 or newer. The owner's phone has Android 15.
    - Diagnostics cannot detect every error, for example a wrong answer that looks consistent.
    - Battery use per app is not measurable without system permissions.
19. **Recovery:** revert the merge commit. Diagnostics files live only under `files/diag`, and deleting them is harmless.
20. **Backup:** the incidents file is encrypted like memory.
21. **Physical device:** PENDING. The owner opens ⚙️ → «🩺 صحة إيجل».

**Not done, with the reason**
- **Detekt:** its plugin is compiled against a different Kotlin version than the project's 2.0.21. Adding it needs a version-pinning workaround that was not verified in this pass.
- **LeakCanary instrumentation test:** not added.

Both are owner-approved and left for a later pass.

**First Lint findings, fixed in this pass:**
- `BargeIn.kt`: an `Os.fcntlInt` call without an API-level guard.
- `AttachmentViews.kt`: two `produceState` warnings.

## Fault-injection map (directive §10)

| Fault | Covered by | Status |
|---|---|---|
| 1. Network lost | `RetryPolicyTest` (NO_NETWORK waits), `ExecutionTasksTest` | TESTED (existing) |
| 2. Provider timeout | `DeepSeekNativeProviderTest`, `ModelTransportRetry` tests | TESTED (existing) |
| 3. Broken JSON | `ModelResponseFixturesTest` | TESTED (existing) |
| 4. Engine crash | `DiagnosticsTest.aCrashBecomesASanitizedIncident…` | TESTED |
| 5. Stuck task | `IntegrityRulesTest` stale-running | TESTED |
| 6. Inconsistent task state | completed-with-open-steps | TESTED |
| 7. Partial execution | `TaskRunnerTest` partial tests, `StepVerifierTest` | TESTED |
| 8. Success claimed without proof | `ActionHonestyTest`, done-without-proof | TESTED |
| 9. Approval bypass | approval-evidence, `ExecutionPolicyTest` | TESTED |
| 10. Duplicate action | `TaskRunnerTest` outcome-unknown, replan transaction | TESTED (existing) |
| 11. Damaged data file | `DiagnosticsTest.anUnreadableIncidentsFileIsNeverWiped`, `SecureJsonTest` | TESTED |
| 12. Same error repeated | `IncidentStoreTest` dedup, repeated-failure | TESTED |
| 13. Restart after an incident | `ExitHistoryTest` | TESTED (logic) |
| 14. Fixed error returns | `IncidentStoreTest` REOPENED | TESTED |
| 15. Log storage full | `IncidentStoreTest` cap; store-size rule | TESTED |
| 16. Diagnostics itself fails | `IntegrityRules.run` isolation; `check()` fenced | TESTED (isolation path) |
| 17. Sensitive data in an error | `SanitizeTest`, `HealthReportTest` | TESTED |
| 18. Offline monitoring | No code path uses the network | By construction |
| 19. No model call in routine checks | No provider reference in `iaaa/diag` | By construction; a test seam is PENDING |
| 20. Overhead | — | PENDING (benchmark) |
| 21. Concurrent operations | `ExecutionStoreTest.replanningIsOneTransaction`, START guard | TESTED |
| 22. Killed by Android | `ExitHistoryTest` | TESTED (logic) |
| 23. Evidence partly lost | Crash with no frames gives INSUFFICIENT_EVIDENCE | TESTED |
| 24. Similar symptom, different cause | `IncidentStoreTest` separate causes | TESTED |
| 25. Missed detection | — | PENDING (holdout) |
| 26. False positive | Clean-state and below-threshold tests | TESTED |
| 27. Leak attempt in a report | `HealthReportTest`, `SanitizeTest` | TESTED |
| 28. Not enough data for a root cause | Cause class INSUFFICIENT_EVIDENCE | TESTED |
| 29. Upgrade keeps incidents | Versioned store; `recheck` across builds | TESTED |
| 30. Diagnostics failure does not stop the app | Fenced calls; daemon thread at start | By construction |
