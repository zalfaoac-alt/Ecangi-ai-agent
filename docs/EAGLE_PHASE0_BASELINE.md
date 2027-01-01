# EAGLE — Phase 0 baseline (EAGLE-MED-001)

Recorded 2026-11-27 19:37 (Asia/Beirut).

## Baseline
| Ref | SHA | Meaning |
|---|---|---|
| phase8/work | 7491873 | working branch (all work below) |
| phase7/modules | 9b38e51 | stable branch (owner-approved promotions only) |
| main | dbe5ea0 | untouched |

Recovery package: `eagle-recovery-20261127.zip` (git bundle of all 155 refs, verified with `git bundle verify`,
restore tested by cloning; SHA-256: bundle `8097573f…a29`). Delivered to the owner; limits listed in its RESTORE.md.

CI at baseline: Quality Gate ✅, unit tests ✅ (7491873 pending at writing; 6e74917 ✅), emulator ✅ on 55579a5
(6e74917 emulator failed once on "Failed to inject touch input" = emulator flake, re-checked on later commits).
Signing: fixed debug keystore since 74fce10, so every APK installs over the previous one (owner confirmed installs).

## Capability status (statuses never interchangeable)
IMPL = implemented · UNIT = unit tested · INT = emulator/integration tested · DEVICE = verified on the owner's
Realme C67 · ACCEPTED = owner accepted.

| Capability | Status | Notes |
|---|---|---|
| Chat with DeepSeek tool calling | IMPL UNIT INT DEVICE | daily use |
| Web research with citations, verification, revision | IMPL UNIT INT DEVICE | exam 20/21; source quality ~0.5 |
| Translation / writing in the asked language | IMPL UNIT INT | exam 14/14 |
| Image understanding (Gemini) + thumbnail in chat | IMPL UNIT INT | owner hand-test pending |
| PDF / DOCX / XLSX / PPTX reading | IMPL UNIT | text only, structure flattened (Phase 5) |
| PDF / TXT creation, export, share | IMPL UNIT | DOCX/XLSX/PPTX creation missing (Phase 5) |
| Voice dictation (chat) | IMPL UNIT | owner reported failures earlier; error codes shown |
| Voice conversation 🗣 | IMPL UNIT | no barge-in yet |
| Floating STOP + mic overlay | IMPL UNIT DEVICE | STOP visible and working on device |
| Wake word «إيجل/نسر» (Google recognizer loop) | IMPL UNIT DEVICE | works but beeps; silent engine pending |
| Screen control (Accessibility) | IMPL UNIT DEVICE | refuses complex tasks (photo organising) |
| Phone actions (alarm, timer, calendar, message, call, map, nearby) | IMPL UNIT | open apps pre-filled |
| Calendar / contacts / notifications reading | IMPL UNIT | read-only |
| Reminders & daily tasks (notifications) | IMPL UNIT | device test pending |
| Deep memory (facts, history, BM25, summaries, backup) | IMPL UNIT | uses DeepSeek for extraction; plaintext JSON |
| Temporary chat | IMPL UNIT | isolation partial (see defects) |
| Gemini fallback (no memory sent) | IMPL UNIT | |
| App lock (phone fingerprint/PIN) | IMPL UNIT | device test pending |
| Usage/cost ledger | IMPL UNIT | |
| Follow-up suggestions | IMPL UNIT | |
| Persistent STOP, enable only by owner order | IMPL UNIT | device test pending |
| Dialect/tone mirroring | IMPL (prompt) | exam ST1/ST2 added |

## Outstanding defects / gaps entering Phase 1
1. Authorization is spread over ActionPolicy, ToolPermission, ModuleRegistry, PhoneIntents, ScreenPolicy (1.1).
2. ModuleRegistry register()/enableByDefault interaction to verify (1.3).
3. Outbound data policy: user messages and history may reach Gemini in fallback (1.4).
4. Scheduling: weekly recurrence missing, PendingIntent id collisions possible, completion status not verified (1.5).
5. Temporary chat: SourceLedger and memory reads still active (2.7).
6. Memory: plaintext storage, provider-based extraction, no semantic retrieval, no project engine (Phase 2).
7. No task state machine / planner (Phase 3); research benchmark missing (Phase 4); document generation (Phase 5).
8. Voice: no barge-in, no silent wake-word engine, no driving mode.
