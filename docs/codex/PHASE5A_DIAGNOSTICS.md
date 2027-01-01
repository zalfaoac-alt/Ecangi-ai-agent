# EAGLE Phase 5A: Self-Diagnostics, Observability and Proven Reuse

**Codex work order.** Written by Claude on 2026-11-28 from ChatGPT's directive, which the owner approved.

**When.** Run this right after T3 (`phase8-codex/documents`, in progress) and before T4.

**Out of scope.**
- Git or GitHub integration from the app. That is Phase 5B.
- Self-modification of any kind.
- Automatic sending of reports.

## 1. Current repository audit

| Item | State on 2026-11-28 |
|---|---|
| Stable baseline | `phase8/work` @ `a8d9cf8`. PR #7 and #8 merged. Unit tests and APK green (run 46147811791). Emulator runs on push. |
| In progress | Codex T3 on `phase8-codex/documents`, head `4a80ace`, not merged. Open draft PR #4 is an old freeze branch; ignore it. |
| Production dependencies | `work-runtime-ktx 2.12.0`, Compose BOM `2024.12.01`, `security-crypto`, coroutines 1.9.0, `okhttp 4.12.0`, `jsoup`, `pdfbox-android`, `android-vad webrtc 2.0.9`. Kotlin 2.0.21, minSdk 26, targetSdk 34. The owner's phone runs Android 15. |
| Test dependencies | `junit 4.13.2`, `org.json`, `kotlinx-coroutines-test 1.9.0` (already present), AndroidX test, `work-testing`. |
| Existing logging and audit | `selfimprove/FailureLog` (encrypted), `selfimprove/SelfObservation`, `modules/ModuleAuditLog`, the task audit trail in `ExecutionStore` (every state change), `SourceLedger`, `ProviderFailure`. |
| Existing state engines | `TaskMachine` (legal transitions), `StepVerifier` (VERIFIED / EXECUTED / PARTIAL / FAILED), `ActionHonesty` (claims vs outputs), `GoalStore`, `RetryPolicy`, `ExecutionWorker` (WorkManager), `ScheduledWorker`. |
| Storage | Everything goes through `SecureJson` (Keystore AES-GCM, fails closed). |
| Not present | Crash capture, `ApplicationExitInfo` reading, an incident store, build SHA in the APK, health screen, fault-injection suite. |

**Reuse decisions.**
- The structured event store is the existing `FailureLog`, extended. Do not write a second log.
- Rules read `TaskMachine`, `StepVerifier`, `GoalStore` and `RetryPolicy` directly. There is no parallel source of truth.
- Periodic checks run on the existing `WorkManager`.

## 2. Technology evaluation matrix

All candidates below are Apache-2.0 open-source or platform APIs. Codex verifies the license and the latest version compatible with Kotlin 2.0.21 / AGP before pinning, and records both in the ADR.

| Candidate | Purpose | Offline, no server | APK / runtime cost | Decision |
|---|---|---|---|---|
| `ApplicationExitInfo` (API 30+) | Why the process died last time: crash, ANR, low memory, user or system stop. Read after restart. | Yes, platform | None | **ADOPT**. Guard with `SDK_INT >= 30`. Below 30, report "coverage unavailable". |
| `ApplicationStartInfo` (API 35) | Startup time and start reason | Yes, platform | None | **ADOPT PARTIALLY**. Use only on API 35+. |
| `Thread.setDefaultUncaughtExceptionHandler` | Persist a sanitized crash record before the process dies, then chain to the previous handler | Yes, platform | Negligible | **ADOPT** |
| `StrictMode` | Main-thread disk/network violations | Yes, platform | Debug cost | **TEST ONLY**. Enable in instrumented tests, never in the owner's APK. |
| `Debug.MemoryInfo`, `Process.getElapsedCpuTime`, `BatteryManager`, `TrafficStats` | Memory, CPU, battery and network measurements | Yes, platform | Sampled on demand | **ADOPT PARTIALLY**. Sample at incident time and at the daily check, never continuously. |
| WorkManager (existing) | Periodic self-check | Yes | Already shipped | **ADOPT (reuse)**. One daily check. Respect Doze. No parallel scheduler. |
| ACRA | Crash report collection and sending | Only with sending disabled | Adds a library | **REJECT**. Its value is reporting to a server. Local capture is fully covered by the two platform APIs above, more simply. |
| LeakCanary | Memory-leak detection with heap dumps | Yes | Heavy (heap dumps, notifications) | **TEST ONLY**, `androidTestImplementation` only. CI ships the debug APK to the owner, so `debugImplementation` would put it on his phone. Needs owner approval. |
| Shark (standalone) | Heap analysis on demand | Yes | Heavy | **REJECT** for now. No measured need. |
| Timber | Logging facade | Yes | Small | **REJECT**. It gives no structure, retention or encryption. Extending `FailureLog` does. |
| OpenTelemetry Android | Traces, spans, metrics | Needs an exporter or collector to be useful | Heavy | **ADOPT PARTIALLY (concepts only)**. Use its data model (trace id, span id, event name and attributes, parent) in our event schema. No SDK. |
| AndroidX JankStats / Benchmark | UI jank and benchmarks | Yes | Library | **TEST ONLY / later**. Startup comes from `ApplicationStartInfo`. Revisit if jank is reported. |
| `kotlinx-coroutines-test` | Timeouts, races, virtual time | n/a (tests) | Already present | **ADOPT (reuse)** |
| Kotest (property-based) | Generated cases | n/a | New test framework | **REJECT**. It would mean a second framework. Write small deterministic generators in JUnit4 for state-machine property tests. |
| Detekt | Kotlin static analysis in CI | n/a (CI) | CI only | **ADOPT in CI**, on a baseline file so existing code is not blocked. Needs owner authorization (gradle and `.github` are frozen). |
| Android Lint | Android/security lint | n/a (CI) | Already in AGP | **ADOPT in CI** (`lintDebug` with an HTML artifact). Needs owner authorization for `.github`. |
| OkHttp MockWebServer `4.12.0` | Local fault injection: drops, timeouts, broken JSON, HTTP errors | n/a (tests) | Test only | **TEST ONLY**, `testImplementation`, same version as okhttp. Needs owner approval as a new test dependency. |

## 3. Architecture (ADR-5A)

Four layers. The quota rule applies: routine monitoring makes **zero** model calls.

1. **Capture**
   - `DiagnosticsCapture` installs the crash handler, which writes a sanitized record synchronously and then chains to the previous handler.
   - At start it reads `ApplicationExitInfo` and `ApplicationStartInfo`.
   - Engines report through one call, `Diag.event(component, name, attrs, traceId)`, which goes into the extended `FailureLog`. It is never a second store.
2. **Rules**
   - `IntegrityRules` are pure functions over existing state:
     - illegal or stale `TaskMachine` states, and RUNNING with a stale lease;
     - steps marked DONE without proof, and PARTIAL or OUTCOME_UNKNOWN left open;
     - dependency violations;
     - retry loops (attempt counters and audit repetition);
     - `ActionHonesty` contradictions (logged by ChatTurn);
     - approval-hash mismatches;
     - storage `Damaged` events;
     - store-size growth;
     - a missed daily heartbeat.
   - A missing proof is reported as **UNPROVEN**, never as FAILED.
3. **Incidents**
   - `IncidentStore` is encrypted and capped (200 incidents, 64 KB evidence each, oldest closed first).
   - Each incident has a fingerprint: `component | rule | exception type | top 3 sanitized frames | error code`.
   - Each incident keeps severity P0–P4, count, first and last seen, affected builds, and lifecycle (DETECTED → TRIAGED → FIX_PROPOSED → FIX_DEPLOYED → VERIFICATION_PENDING → VERIFIED_RESOLVED, plus REOPENED and INSUFFICIENT_EVIDENCE).
   - A new build never closes an incident. Closing needs a rule re-check that passes on the new build.
   - A P0 is never merged into a lower-severity fingerprint.
4. **Report**
   - The **Health** screen is reached from ⚙️. It shows overall status, engines, open incidents, evidence, root-cause class (CONFIRMED / PROBABLE / UNKNOWN / INSUFFICIENT_EVIDENCE) and coverage limits.
   - Status is never HEALTHY when checks are stale (over 26 h) or coverage is partial.
   - Export to JSON and Markdown goes through the Android share sheet, only when he taps it.
   - The Markdown export names the suspected files and engines so reviewers do not re-read the repository.

**Build identity.** Add `BuildConfig.GIT_SHA` from `GITHUB_SHA` ("local" otherwise) and `BuildConfig.VERSION_NAME`. This requires `buildFeatures.buildConfig = true` in `app/build.gradle.kts`, which is frozen. The owner's authorization must be recorded in the commit.

**Sanitizing.**
- Every string passes `SecretFilter` before it is stored and again before it is exported.
- Messages, page, file and photo contents are never stored. Only types, codes, counts and hashes are.

## 4. Batches

Every batch follows these rules:
- Branch `phase8-codex/diag-<n>` from current `phase8/work`.
- Write the tests for the batch first.
- Use the §0 rules of `ROADMAP_STAGE3_STAGE4.md`: no file over 300 lines, no frozen file without written authorization, tests only grow.
- Rollback is reverting the batch's merge commit. Each batch is independently revertible because it is behind its own call sites.

**D1 — Build identity and capture.** Baseline `a8d9cf8` or later.
- Create:
  - `iaaa/diag/DiagnosticsCapture.kt`
  - `iaaa/diag/ExitHistory.kt` (`ApplicationExitInfo` and `ApplicationStartInfo` mapped to records, pure mapping tested)
  - `iaaa/diag/Diag.kt` (event API)
- Extend `FailureLog` with a structured event schema: `traceId`, `spanId`, component, name, attrs, ts and build. Keep the old entries readable.
- Install the handler in `CleanChatActivity`, `ExecutionWorker` and `EagleAccessibilityService`, at the same sites as `DeviceKey.init`.
- Edit `app/build.gradle.kts` for the build identity, with authorization.
- Tests:
  - the handler chains and still crashes the process;
  - the record is sanitized (a key-like string never appears);
  - exit reasons are mapped;
  - API < 30 reports "unavailable";
  - old `FailureLog` entries still decode.
- Accept when:
  - after a forced test crash and a restart, the incident is present with its build SHA;
  - zero network or model calls.

**D2 — Integrity rules.**
- Create `iaaa/diag/IntegrityRules.kt` (pure), plus `iaaa/diag/RuleSet.kt` if it is needed to stay under 300 lines.
- Each rule has an id, severity, a predicate over the existing stores, and an expected-vs-observed text.
- Rules run:
  - at app start;
  - in the daily WorkManager check (reuse `ExecutionTasks` scheduling patterns, with a unique periodic work name);
  - after each `ExecutionWorker` run, cheap rules only.
- Tests: one positive and one negative case per rule. For TaskMachine, a generator walks random event sequences and checks that every stored state is reachable.

**D3 — Incident store, fingerprint and lifecycle.**
- Create `iaaa/diag/IncidentStore.kt` (encrypted, capped) and `iaaa/diag/Fingerprint.kt`.
- Tests:
  - dedup of the same cause;
  - same symptom with a different cause gives two incidents;
  - a P0 is never hidden;
  - REOPENED when a resolved fingerprint returns;
  - the cap evicts the oldest closed incident first;
  - a corrupted store degrades safely: the app runs and the health screen says "diagnostics store unreadable".

**D4 — Root cause, report, export.**
- Create:
  - `iaaa/diag/RootCause.kt` (deterministic correlation by trace id and time window, with a confidence class)
  - `cleanv2/components/HealthScreen.kt` (entry under ⚙️; buttons stack vertically, since narrow screens are a known issue)
  - `iaaa/diag/ReportExport.kt` (JSON and Markdown)
- The optional AI analysis is a button, off by default, and needs his approval for each use (LEVEL 4). Leave it out entirely if time is short; it is not required to accept the batch.
- Tests:
  - an export never contains a secret;
  - no HEALTHY when checks are stale;
  - the Markdown names the component and the files from a static component→paths map.

**D5 — Watchdog, resources, self-integrity.**
- Watchdog:
  - a stuck task is a stale lease beyond `STALE_LEASE`;
  - a provider timeout or ANR comes from `ApplicationExitInfo`;
  - a retry loop is more than N identical audit events in a window.
- Resource ledger, per day: model requests, tokens (from provider responses where present; marked "estimated" or "unavailable" otherwise), latency, retries, `TrafficStats` bytes, store sizes, and a battery sample.
- Self-integrity: a heartbeat timestamp, a "last successful check" time, rule exceptions isolated per rule, and a cap on time and memory per run. If the diagnostics engine throws, the app continues.
- Tests: the stale heartbeat is detected at the next start; a rule throwing does not stop the others; no model call during the daily check (assert on the provider seam).

**D6 — Fault injection, holdout, CI quality.**
- Add MockWebServer tests for scenarios 1–3, 18 and 19 of the directive. Each scenario of directive §10 maps to a unit or instrumented test, or to a documented "not testable here".
- Build a **holdout fault suite** (≥15 faults) written before the rule tuning and never edited after its baseline run. Record detection rate, missed detections, false positives, latency, evidence completeness and dedup accuracy.
- Measure overhead with `Debug` and `Process` before and after on the emulator.
- CI (with authorization): Detekt on a baseline, `lintDebug`, and the LeakCanary instrumentation test.
- Deliver `docs/PHASE5A_RESULTS.md` covering all 21 items of directive §12, honestly marked IMPLEMENTED, TESTED, VERIFIED or PENDING. Physical-device verification is the owner's.

## 5. Owner's approval — GRANTED 2026-11-28 15:14 (he delegated the decision to Claude: «أنت الخبير… أريد أن يكون كل شيء أفضل ممكن»)
Authorized, to be quoted in the commits that use them: (1) `app/build.gradle.kts` BuildConfig edit for GIT_SHA/version;
(2) test-only `com.squareup.okhttp3:mockwebserver:4.12.0` (testImplementation) and LeakCanary instrumentation
(androidTestImplementation only, version verified for Kotlin 2.0.21/AGP); (3) `.github` CI additions: Detekt with a
baseline (non-blocking for existing code, blocking for new findings), `lintDebug` report, the leak test in the emulator job.
Nothing else in frozen files. The original list follows for reference.

### Items covered by this approval

1. Editing `app/build.gradle.kts` for `BuildConfig` (build SHA).
2. Test-only dependencies: OkHttp `mockwebserver:4.12.0` (`testImplementation`) and LeakCanary instrumentation (`androidTestImplementation`). Neither reaches his phone.
3. CI changes in `.github`: Detekt with a baseline, `lintDebug`, and the leak test. They cost GitHub Actions minutes.

No new production dependency, permission or network host is needed.
