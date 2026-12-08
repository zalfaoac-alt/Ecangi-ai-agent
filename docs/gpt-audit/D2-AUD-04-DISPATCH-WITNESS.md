# D2-AUD-04 — missing dispatch ledger after initialization

Baseline: `27afeb7634d1b3db1fd9946128859a84d296f483`. Exact JVM RED: older approved snapshot restored after removing all fixture *ledger* copies. The synthetic executor ran twice and task was reported COMPLETED. This involved only a local temporary test file and no user or device effect.

Root cause: the reader interpreted no current or backup dispatch files as a brand-new empty journal, which was indistinguishable from loss of its initialized history.

Correction: retain a separate, data-free witness of journal initialization, forced to local storage before dispatch. Do not make an empty journal when its witness exists; fail closed through the existing HELD → OUTCOME_UNKNOWN path. Legacy valid journals are not reset or rewritten solely to migrate the witness; the next genuinely new spend adds it. Existing full ledger checks remain unchanged. No Android/authorization policy changes.

Testing: local 82/82 (four new tests exercise encrypted store reopening, legacy ledger preservation, witness-only crash window and the maximum entry limit). The existing fence/runner unit regression cases also ran. Original GitHub JUnit evidence is separate. This does not verify Android device fsync, legacy history loss *before* any witness has been written, or loss of both all journal files and the witness. Such a total loss must not be described as recovered; the independent rollout needs to review migration/restoration and the remaining process-death, Stop, stale worker and exact owner-authorized retry cases. No merge, signing, APK publication, or D2 closure.
