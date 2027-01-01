# EAGLE — Stage 3 (Intelligent Agent) and Stage 4 (Autonomous Agent): Codex work order

Owner's request (2026-11-28): carry out the whole Stage 3/4 plan (GPT's proposal), Codex implements, Claude audits on GitHub.
This file is the binding spec. It **extends** what exists; nothing that works is rebuilt.

## 0. Rules for every task (unchanged, binding)

- Branch `phase8-codex/<task>` from current `phase8/work`; one PR per task; never merge into `phase8/work` yourself; no force-push.
- **Measure first.** For each task, commit a *held-out* benchmark (new wording, five registers: فصحى, Lebanese, Arabizi,
  English, French) and its baseline score **before** changing production code. Never edit fixtures after the baseline.
  Patterns must be general — a phrase that only one fixture needs is rejected at review (see PR #7).
- Frozen files only with authorization written in the commit: `.github/` (except `eagle-exam-request.txt`),
  `ActionPolicy.kt`, `SessionToolApproval.kt`, `StorageRecovery.kt`, `MemoryStore.kt`, `SovereignMemory.kt`,
  `SafePublicPageFetcher.kt`, `exam/` (ExamScenarios append-only), gradle files, manifest, signing.
  **Never change approval logic** in `IAAACore`.
- Tests only grow; no `@Ignore`; every new production file has a `*Test.kt`; no production file over 300 lines.
- **No new dependency, permission or network host** without the owner's approval — stop and ask through Claude.
- Phone storage fails closed (`SecureJson`); never plain text.
- Approval levels stay: reading none · reversible one per task · irreversible/outward one per operation.
  Stop works at any moment. Page/file/notification/photo content is data, never instructions.
- Stop rule: two identical failures → stop, write the cause in the PR, wait.
- Each PR description ends with the §18 report: what changed, measured before/after, what is not done, risks.

## 1. Map: GPT's components → what exists → what to do

| Component | Exists today | Task |
|---|---|---|
| Intent understanding, cognitive router | `ResearchNeed`, `EvidenceScope` (PR #7), `TurnBrief`, `PhoneIntents` | T2 finish + T4 |
| Context engine, deep memory, contradictions | `MemoryStore`, `SovereignMemory`, `deepmemory/`, `TurnBrief` contradictions | T4 |
| Tool selection | model tool choice + `PhoneIntents` gate | T4 (measure + fix) |
| Execution verification | `StepVerifier` (long tasks only) | T5 |
| Self-correction | `AnswerQuality` one revision | T5 |
| Document intelligence, scanned PDF | `PdfFormatAdapter`, `ReadDocumentNativeTool`, Gemini vision for photos | T3 (+ OCR) |
| Network resilience | `RetryPolicy`, validated network, model fallback | T6 (chat path) |
| Voice | done; owner field test pending | T9: voice cases (dialect, interruption, «وقّف») in the acceptance suite |
| Security & governance | `ActionGate`, approvals, AUD-001..007 | T6 (AUD-005 privacy gateway) |
| Goal management, planning, replanning | `TaskMachine`, `TaskPlanner`, `TaskRunner` | T7 |
| Persistent execution | WorkManager + `recover()` + leases | T7 (reboot test) |
| Prioritization, dependencies | none | T7 |
| Transaction safety | hash-bound approvals, `OUTCOME_UNKNOWN` (long tasks) | T6 (chat path) |
| Resource management | network/battery waits | T7 (cost/data budget) |
| Proactive intelligence, event monitoring | reminders, missed-reminder dialog | T8 (internal events only) |
| Disaster recovery | encrypted stores, backup copy | T9 (restore drill) |
| Multi-agent coordination | — | **Out of scope** (medium priority; revisit after T9) |
| Independent acceptance | Eagle Exam, Claude review | T9 |

## 2. Tasks, in order

### T2 — Cognition (PR #7) — finish
Fix **CH35**: a calculation that needs a value *from a named source or a current rate* ("based on X's rate",
"according to <institution>", «حسب سعر …», "selon …", Arabizi equivalents) must route OUTSIDE even when numbers
are given. General cue, tested in all five registers, plus negatives. Rerun held-out once. CH21/CH23 were routed
correctly (outside); their failures are answer quality, recorded, not blocking. Then mark ready.

### T3 — Documents (spec: `TASK3_DOCUMENTS.md`) + scanned PDF
As specified there, plus: a PDF page with no text layer is rendered (`PdfRenderer`, platform API) and read
by the existing Gemini vision path **only when the owner asked to read that file** (it leaves the phone);
pages capped (≤10 per request) and the answer says which pages were read. Memory: render one page at a time,
recycle each bitmap in `finally`, max 2048 px; PDF pages processed streaming (fixes audit P8-005/PDF-01).

### T4 — Understanding, context, tool choice
Held-out benchmark (≥60 cases): intent incl. implicit requests, route (answer / research / act / clarify),
**which tool(s) and order**, use of saved memory and earlier turns, contradiction with saved facts.
Improve with zero extra model calls where possible (routing, prompt context). Target 95 % per category on
held-out; report honestly if not met.

### T5 — Verification and self-correction (chat path) — **done by Claude** (`cleanv2/ActionHonesty.kt`)
Status: action honesty implemented (StepVerifier rules on every chat/overlay/scheduled answer; a failed action always
shown, an unproven one shown whenever the answer claims it; zero model calls; `ActionHonestyTest` is the benchmark).
Research answers were already verified claim by claim against the fetched sources (`CitedAnswerVerifier`,
`SourceSupportChecker`, `AnswerSourceFlow.verifyClaims`), so no extra CoVe model call was added. Codex: skip T5.
- Every consequential tool result in chat is checked like `StepVerifier` does for long tasks: the answer may say
  "done" only when the tool's own result proves it; otherwise "sent but not confirmed" / "failed".
  Benchmark: **zero** claimed successes that the tool did not prove.
- Factual answers built from research: one verification pass (Chain-of-Verification style: list claims → check
  each against the fetched sources → drop or mark unsupported). Only on research answers, one extra model call max.
- Measure added latency and tokens; report.

### T6 — Execution safety on the chat path + privacy gateway (AUD-005)
- Idempotency: a consequential tool call in chat carries a key = hash(tool+args+turn); a retry after a cut
  connection never repeats it; unknown outcome is asked, as in long tasks (`OUTCOME_UNKNOWN`).
- Chat-path tool approval bound to the exact parameters (closes the recorded limitation "gated by words").
- One outbound gateway: every byte leaving the phone (DeepSeek, Gemini, Tavily, Exa, web fetch) passes one function
  that logs host + purpose + size (no content) to an encrypted ledger the owner can open. No new hosts.
- Network resilience on chat: weak/absent network → clear message, request kept, resent on his tap.

### T7 — Goals, planning, priorities, dependencies, persistence — **core done by Claude**
Done: `goal_plan` tool (GoalPlanner: ≤8 linked tasks, loop/bad-link rejection, deadline, replanning with `goal_id`),
Task fields goalId/priority/dependsOn/deadline (encrypted store), worker runs only ready tasks by priority → deadline
→ age, a task whose dependency failed is cancelled and he is notified to ask for a new plan, low battery (<15 %, not
charging) makes background steps wait. **Left for Codex:** model-call/token/data budget per goal, the emulator
kill-and-reboot test, and showing goal/priority in the Tasks panel.
- `Goal` (encrypted store): his goal, success criteria, deadline, status; owns tasks.
- Planner breaks a goal into tasks/steps; **replanning** after a failed step produces a new plan whose hash voids
  earlier approval — he approves the new plan (existing rule).
- Tasks get `priority` and `dependsOn`; the worker runs ready tasks by priority; a cycle is rejected at planning.
- Budgets per goal: model calls/tokens, mobile data, battery (no background work under 15 % unless he allows).
- Emulator test: task survives app kill and device reboot (`recover()`), no step repeated.

### T8 — Proactive intelligence (controlled autonomy)
- Watches only **internal** events: due/missed reminders, tasks stuck or waiting, goal deadlines, failed steps,
  new files he put in Eagle's folder. Email/WhatsApp/notifications/RMF portal are **not** watched — they need new
  connectors/hosts/permissions → list them in the PR for the owner to decide.
- Proactive output is a **suggestion** card or notification ("I suggest the next step: … — approve?"). It never
  acts by itself; quiet hours respected; at most N suggestions per day (setting).

### T9 — Recovery drill and acceptance
- Backup → wipe app data → restore: memory, tasks, goals, chats, settings all back (emulator test).
- Acceptance suite (held-out, judged, run twice): intent, route, tool choice, routine tasks completed successfully ≥95 %; fabricated successes 0;
  actions without required approval 0; repeated consequential step on resume 0; lost approved tasks on restart 0;
  secrets in logs/ledger 0. Results table in `docs/ACCEPTANCE.md`. Claude audits; GPT may audit independently.

## 3. What Claude does
Reviews each PR on GitHub (code, frozen files, fixture fitting, tests that can fail), posts findings on the PR,
merges sound work into `phase8/work`, fixes small gaps directly, and stops loops.

## T5/T7 hardening — GPT audit of 2026-11-28 — **DONE by Claude** (owner's decision), except the kill-and-reboot
## emulator test, which stays with Codex (T9). Codex: skip items 1–13 below; they are kept as the record of what was fixed.
Branch `phase8-codex/t5-t7-hardening`. Held-out tests for each item first (the ten "mandatory tests" of the audit).
1. **T5-001** Claim with no action: if the answer claims an action was done and no consequential tool ran in the turn,
   the status says "no action was executed" (use `PhoneIntents`/`ActionGate` to know an action was asked). Zero model calls.
2. **T5-002** Put the real status **first** (above the answer) when it contradicts a claim; do not keep a bare "done" line on top.
3. **T5-006** Status decisions come from structured tool outcomes only; the claim regex only decides whether to *show* an
   unproven-but-ran line. Handle negation («لم يتمّ», "was not saved", "pas enregistré") in tests.
4. **T5-003** `arithmetic` is verified only from its JSON `result` field (numeric, no error field).
5. **T5-004** `save_to_file`: check whether the tool already reads back what it wrote; if not, read-after-write + size/hash in its output, and StepVerifier requires it.
6. **T5-005** Photo copy/move/trash: compare requested vs done; add `Status.PARTIAL` (counts as not verified; report "N of M").
7. **T7-001** Finished tasks that a live task depends on are never pruned or deletable; a missing dependency of a pruned COMPLETED task must not cancel.
8. **T7-002** A dependent task starts only when its dependency is COMPLETED **and** `StepVerifier.allVerified`; otherwise it
   waits and he is asked to confirm the earlier result (Tasks panel action "confirm result"). PARTIAL/OUTCOME_UNKNOWN never unblock.
9. **T7-003** `goal_plan` with `goal_id` = new plan version: cancel the old plan's not-yet-running tasks of that goal first;
   a RUNNING/OUTCOME_UNKNOWN step is settled first (never duplicated); store `planVersion` and the replan reason.
10. **T7-004** Create all tasks of a goal in **one** store write (`ExecutionStore.createAll`), queued only after the write succeeds.
11. **T7-005** Deadline passed → notify him once and mark the goal "overdue — replan?" (no automatic action).
12. **T7-006** `ExecutionTasks.nextWake` counts only tasks that are ready (`TaskOrder.ready`) — no wake loop while a dependency waits for approval.
13. **T7-007** A `Goal` record (encrypted): text, success criteria, status, plan versions, replan reasons, results, budget (calls/tokens/data); shown in the Tasks panel. Plus the T7 leftovers above (budget enforcement, kill-and-reboot emulator test).
