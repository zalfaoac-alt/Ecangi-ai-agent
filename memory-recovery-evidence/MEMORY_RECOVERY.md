# Automatic memory and recovery

Owner order of 2026-12-23 and GPT findings AL-MEM-01 to AL-MEM-06. The owner's own steps (Arabic) are in
`MEMORY_RECOVERY_OWNER_AR.md`.

## Three locks that are not the same

| Lock | What it protects | If forgotten or lost |
| --- | --- | --- |
| Eagle's app lock | Opening the app. It is the phone's own lock (`AppLock`, KeyguardManager); Eagle has no password of its own. | Changing or removing the phone lock does not touch memory: the memory key is not bound to it. |
| Memory key `eagle_memory_v1` | The stores on this phone. Lives in Android Keystore, never exported. | Nothing it sealed can be opened by anyone. `LostKeyRecovery`, then a restore. |
| Backup credentials | Copies of memory outside Eagle: a passphrase and two recovery codes, each enough alone. | A forgotten one is replaced on the phone without it. On a new phone any other one opens the copy. |

## Backup format EGB2 (`BackupEnvelope`, `KeyWrap`)

A random 256-bit key seals the content (AES-256-GCM, compressed first). That key is wrapped separately under each
credential (PBKDF2-HMAC-SHA256 with its own salt: 600,000 rounds for the passphrase, 120,000 for a 160-bit code). The
header, with all wrapped keys, is authenticated together with the content. There is no master password and no way in
without one of the owner's credentials. The previous format, EGB1, still opens and is still the phone-transfer format.

`RecoveryKeyring` keeps the backup key on the phone, sealed by the memory key, so backups need no typing. Replacing a
credential wraps the same key again; every other credential and every older copy goes on working. The passphrase of
earlier versions is carried over without asking for it. Codes are shown once and stored nowhere.

A copy written before a replacement still opens with the credential that was replaced. Copies outside Eagle that must no
longer open with an old secret have to be deleted by the owner.

## Automatic saving

- `MemoryRestoreAccess`: ordinary operations never refuse each other. Changes run one after another; a restore waits for
  those inside, then runs alone; a change that meets a restore waits for it.
- `rememberWords` and `ExperienceKeeper`: a failed save is shown on the memory screen. An observation that cannot be
  counted waits in the sealed `learning_inbox.json` and is counted once later. Learning days are never dropped.
- `BackupRun` writes after each answer and `BackupWorker` every 12 hours, to: Eagle's own storage, one or two folders, and
  two alternating cloud documents (these at most hourly after answers). Each write goes to the older of two files, is
  read back and compared byte for byte. Dated copies stay beside them: the last 7 days and the first of each of 12 months.
- `BackupLedger` keeps, for each place, the last checked copy and since when it fails. After two days of failure a
  notification says so. A backup that cannot start (memory unreadable, too large, unfinished restore) is recorded.

## When protection is called active (`RecoveryReadiness`)

Two enrolled credentials, both typed back and proven to open the current copy; two fresh checked copies outside Eagle; one of
them away from the phone; nothing failing. Until then the screen says what is missing. Phone storage is not counted
as away; a memory card, a cloud app or the offline file is.

## Recovery

- **New phone, reinstall, no primary place:** any copy with any one credential. The restore is checkpointed, verified
  record by record and resumable (existing engine). The same credentials then go on working on the new phone.
- **Memory key lost:** `LostKeyRecovery.prepare` first opens a copy with a credential, then moves everything the lost
  key sealed into `lost-key-<time>/` (nothing is deleted). Eagle is restarted and the copy is restored.

## Limits

- One backup file holds at most 32 MB of memory text. Beyond that no new copy is made; this is shown and notified.
- A cloud app's document reports what the app accepted; when it reaches the cloud depends on that app.
- If every credential is lost **and** the phone or its memory key is lost too, the copies cannot be opened by anyone.
- Memory added after the last copy exists only on the phone until the next copy.

## Evidence

| Requirement | Test |
| --- | --- |
| Automatic persistence, failures kept and shown | `ExperienceKeeperTest`, `MemoryWriteHealthTest`, `BackupRunTest`, device phase `concurrent` |
| Concurrency, deadlock, starvation, Stop | `MemoryRestoreAccessTest`, device phase `concurrent` |
| Termination during writes, durability after restart | `test-memory-transfer.sh`: SIGKILL in an open transaction; SIGKILL during a backup, three rounds; phase `same` |
| Phone (application) lock forgotten or reset | phase `same` after setting, changing and removing the lock |
| Backup passphrase forgotten or reset | `RecoveryKeyringTest`, phase `enroll` |
| No original password, device, installation, primary place | phase `restore`, after uninstalling, with recovery code 2 and the offline file only |
| Independent mechanisms | `BackupEnvelopeTest`, `RecoveryRehearsalTest`, `RecoveryPlacesDeviceTest` |
| Interrupted backup and restore, corrupted and unauthorized | phases `restore`, `backup-kill`; `MemoryBackupSlotsTest`, `BackupPlacesTest`, `BackupEnvelopeTest` |
| Migration, key preservation | `RecoveryKeyringTest`; phase `enroll` starts from an EGB1 file |
| Memory key loss | `LostKeyRecoveryTest`; phases `lose-key`, `prepare`, `restore-from-phone` |

The device phases compare all records of both memories after every step.

The recovery screen itself: `RecoveryScreenAcceptanceTest` (Android), `RecoveryStateTest`. The whole path from his words to
an opened copy: `MemoryProtectionFlowTest`.
