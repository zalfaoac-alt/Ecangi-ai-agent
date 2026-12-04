# EAGLE independent foundations: corrective stages 5–7

Base: `c3109c835957873c6894efbcbeec990e75c6c209` from `phase8/integration-stage1-2`. These changes do not merge or assert closure of earlier stages. No model, account or outbound service is used by the new tests.

## Stage 5 (F-S03)
Numbered click/type actions bind to a single-use snapshot token, the active window and the same refreshed node. An invalid, changed or obsolete snapshot cannot fall back to screen coordinates. Inputs that Android does not support are refused rather than replayed. The Android acceptance uses a debug-only inert button and input. The motion controls (scroll, back, home), complete sensitive-control detection across diverse apps and Realme handset behavior are not claimed by this test. Android has no cross-process transaction that makes external UI changes atomic with the action.

Reference: [Android AccessibilityNodeInfo refresh and performAction](https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo).

## Stage 6 (B05/F20)
Immediate dispatch remains a serial WorkManager lane. Delayed clock/retry and connectivity signals never execute an action directly and are not prerequisites of fresh immediate work. Phase 1's persisted task states and existing leases remain authoritative. The Android acceptance checks an urgent arithmetic job completing once while old and deferred work wait, and a deferred retry waking at or after its time. This is not a guarantee of Android wake-up latency or preemption of a worker already running.

Reference: [Android WorkManager unique work and chain semantics](https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/manage-work), [ExistingWorkPolicy](https://developer.android.com/reference/androidx/work/ExistingWorkPolicy).

## Stage 7 (narrow E01/E04/F16 foundation)
Explicit memories and their trash publish in-memory state only after each corresponding store write. A backup predecessor must validate as an entry list before it is used, and a corrupt store cannot become a new empty store. A failed previous-copy publication does not overwrite a valid primary; a recovered previous copy is kept. Existing encrypted bytes and KeyStore use remain in place; a removed or invalid key is not replaced by plain text. Android acceptance uses a disposable private folder and the emulator's actual Keystore.

Recovery from the predecessor is disclosed as potentially missing newer changes. Emptying the local trash clears both of its automatic generations, not separately retained exports or quarantine artifacts. Local resource checks run on a clock; only actual network errors wait for connectivity.

These are single-store guarantees, not a transactional claim across facts, chats, projects, trash and external backups. E02 multi-store atomicity, E03 verified generation/manifest before any SAF publication, E05 broader state/error disclosures and E06 full clean restore remain separate work.

Reference: [Android AtomicFile write/rename and locking contract](https://developer.android.com/reference/androidx/core/util/AtomicFile). This project uses a same-directory flushed temporary file and atomic rename rather than adding another storage dependency. It uses its own lock because atomic replacement alone does not serialize writers. [SQLite atomic commit](https://www.sqlite.org/atomiccommit.html) is the comparison for a future multi-store transaction design, not something this branch introduces.

Known carry-over before release: a rollback of the shared task store to its older generation may require reconciliation of previously attempted consequential operations. This branch does not change that shared task policy.

Integration emulator runs are pinned to the same candidate. The inert screen fixture explicitly keeps the original casing of its labels; diagnostics distinguish the Android window and node count without logging unrelated screen text.
