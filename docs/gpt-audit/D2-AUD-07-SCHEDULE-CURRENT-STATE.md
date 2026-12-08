# D2-AUD-07 — do not execute recovered stale schedule state

Baseline: `d2a7a9867ed723d1ed1a13b96934a52289aea555`. D2 remains open.

A controlled fixture writes a schedule, cancels it (disabled primary, enabled previous generation), then corrupts the sealed primary. The old reads used by alarm delivery, startup/reboot/time-change planning and WorkManager exposed the enabled previous record. In a second fixture, deleting the primary while retaining that older generation allowed a new write to carry forward the formerly enabled record. These fixtures use real ScheduleStore, SecureJson, disk I/O and a synthetic test key. No Android notification or external service was used.

The earliest divergence is treating an inspectable fallback as authority for execution or writes. The candidate preserves read-only fallback while requiring a readable current primary for scheduling, execution and mutations. A new store is still permitted when neither generation exists. Recovery under double loss is not established. The change neither certifies Android alarm registration/delivery nor alters Stop, authorization, actual notification, or retry timing policy.

Local focused JVM: RED 2 failures of 12, GREEN 12/12. The RED harness uses an extension adapter for the new named argument, delegating to the exact original production methods; the original ScheduleStore/ScheduledWorker sources are unchanged in RED. Android/WorkManager services unused here have fail-on-call JVM stubs. Hosted tests use the ordinary Android Gradle JVM harness, no substitutes for the selected production types.

Separate diagnostic, **not fixed**: a weekly task with persisted retryAt 07:16, replanned at 07:36 after missing that retry, receives the next weekly slot (seven days later). A focused diagnostic reproduced this after disk reopen. Do not simply resurrect overdue retries: distinguish a known never-started retry from an uncertain effect before permitting a retry after a restart. End-to-end alarm registration, actual notification delivery, retry lifecycle and replay protection remain to be verified.
