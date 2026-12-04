# Stage 7 release checklist

This checklist governs **approval**, not a claim that a change is approved.
Baseline: `68810ada5b26947cb4ceba2dd3fdf579a0b1375e`.
Keep evidence for each row on the candidate's exact commit. An Android build,
successful lint, or a single emulator recovery test cannot close any other row.

| ID | Release evidence required |
| --- | --- |
| E01 | A failed write does not publish facts or change the canonical snapshot; verify by reading both the live store and a reopened store. |
| E02 | Moving entries into and out of trash is all-or-nothing. In-place external-backup restore must also avoid half-committing independent stores, including after interruption. |
| E03 | A new, sealed generation has a validated content manifest, is read back through the provider, and cannot truncate or replace the last verified generation. Failure and unsupported provider behavior are observable. |
| E04/F16 | Corrupt data is not an empty store. If a task's latest execution history is missing or damaged, no older queued state may resume execution automatically. Existing files remain available for reconciliation. |
| E05 | Save and summary failure is distinct from success; display confirmed, provisional, inferred and conflicting evidence without silently treating one as another. |
| E06 | Restore a synthetic backup on a clean profile with Android storage and Keystore; verify each declared section. Confirm that no runnable tasks, approvals or device keys are imported. |

## Limits on claims

- An older valid version of a task store is unsafe to activate automatically.
  Rejecting automatic fallback does not prove detection of an arbitrary privileged
  replacement of the whole app data directory. Android platform backups and device
  transfer exclude that directory, and the EAGLE memory backup must not import tasks.
- Atomic publication of one encrypted file is not a transaction across independent
  files. A multi-store restore requires its own interruption and recovery evidence.
- Synthetic SAF providers and Android emulators do not establish Realme behavior or
  the capabilities of a third-party document provider.
- Local tests must use inert data and tool callbacks. Do not call external tools or
  activate a model to prove a storage invariant.

References: [Android AtomicFile](https://developer.android.com/reference/androidx/core/util/AtomicFile),
[Android DocumentsContract](https://developer.android.com/reference/android/provider/DocumentsContract),
[SQLite atomic commit](https://www.sqlite.org/atomiccommit.html).
