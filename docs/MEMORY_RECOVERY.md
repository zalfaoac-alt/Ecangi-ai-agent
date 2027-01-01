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

The header ends with the number of the write. Of two alternating copies the later one is told by that number, never by the
phone's clock, and a file that cannot be proven is overwritten before a proven one.

The two copies must be two files. One file chosen twice is refused and the earlier choice stays. A provider that gives one
file under two names is noticed because both read back alike: the copy is reported as failed and the good one is not touched.

`RecoveryKeyring` keeps the backup key on the phone, sealed by the memory key, so backups need no typing. Beside it, sealed
the same way, is what each credential turns into (PBKDF2). Replacing a credential therefore makes a new backup key and wraps
it for the credentials that stay, without asking for them: the replaced secret opens nothing written from then on. New
copies get new names; older ones stay as they are. On a new phone only the typed credential is known at first. If one is
replaced there, the key changes at once all the same, because whoever has the replaced secret and an old copy knows the old
key. A remaining credential that was not typed there yet cannot be given the new key (`waiting`): it opens every copy from
before, the screen says so, protection is not called active, and one of the two cloud documents keeps a copy it opens. Typed
once (`rejoin`) it opens the new copies too. The passphrase of earlier versions is carried over without asking for it.
Codes are shown once and stored nowhere. A credential never changes while copies are being written.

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
- When neither version of `learning_experience.json`, `learning_inbox.json` or `schedules.json` opens, both are kept aside
  (`.damaged-<time>-lost`) and no copy is made, so an empty section never replaces the good one. The memory screen
  shows the loss; copies go on after the owner restores or starts afresh.

## When protection is called active (`RecoveryReadiness`)

Two enrolled credentials, both typed back and proven to open the current copy; two fresh checked copies outside Eagle; one of
them away from the phone; nothing failing. Until then the screen says what is missing. One folder chosen twice, or a folder
inside the other, is one copy. Phone storage is not counted as away. A memory card is, and so are Drive, Dropbox, OneDrive,
Box, Nextcloud and ownCloud; an unknown app is not, because a file manager answers the same calls as a cloud.
A result that arrives after he chose another place says nothing about the new one.

## Recovery

- **New phone, reinstall, no primary place:** any copy with any one credential. The restore is checkpointed, verified
  record by record and resumable (existing engine). The same credentials then go on working on the new phone.
- **Memory key lost:** `LostKeyRecovery.prepare` first opens an encrypted copy with a credential, then moves everything the
  lost key sealed into `lost-key-<time>/` (nothing is deleted or replaced there). Eagle is restarted and the copy is restored.

### If Eagle dies during recovery from a lost key

`LostKeyJournal` writes each step down before it is taken.

| Dies during | At the next start | Until then |
| --- | --- | --- |
| Moving files, stores, databases or the keyring | `VaultInstaller.install` finishes the move into the same folder before any store is opened | memory stays closed |
| Making the new memory key | the step is repeated; an existing new key is used | memory stays closed |
| Before the restore | nothing to finish | "a restore is unfinished", no copy is written, protection is not active |
| The restore, before or after its last check | the same copy finishes it (`MemoryRestoreJournal`) | the same |
| After the check, before his credentials are taken over | the restore is asked for once more; it adds nothing twice | the same |

The mark of an older unfinished restore goes aside with the memory it belonged to, so the new restore skips nothing.

## Limits

- One backup file holds at most 32 MB of memory text. Beyond that no new copy is made; this is shown and notified.
- A cloud app's document reports what the app accepted; when it reaches the cloud depends on that app.
- If every credential is lost **and** the phone or its memory key is lost too, the copies cannot be opened by anyone.
- Radar state, added MCP servers, app sessions and background tasks are sealed with the memory key but are not in the
  backup. After a lost key they are kept aside and start empty; he sets them up again.
- While a restore is awaited after a lost key, new memory is kept on the phone but not backed up; the screen and the
  notification say so.
- Learning is joined observation by observation, so two phones add up and a repeat adds nothing. Only counts saved before
  observations were remembered one by one keep the higher of each count.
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
| Death at any step of it (MR-01) | `LostKeyInterruptionTest` (every step), `LostKeyEvidenceTest`; device rounds `die-preparing`, `after-death`, `die-restoring`, `recovered` with SIGKILL |
| Independent audit | `GptRecoveryAdversarialTest`, `GptRecoveryIndependenceDeviceTest` |

The device phases compare all records of both memories after every step.

The recovery screen itself: `RecoveryScreenAcceptanceTest` (Android), `RecoveryStateTest`. The whole path from his words to
an opened copy: `MemoryProtectionFlowTest`.

## Losses and his decision

A loss is always recorded as later than his last decision (`SecureJson.lossTime`), and his decision covers every loss known
at that moment (`VaultRouting.lastLoss`). A phone clock that was ahead or set back therefore neither hides a new loss nor
keeps copies stopped after he decided. A time already used for something set aside is never used again.

The same holds for copies. A failure, a warning or a copy recorded while the clock was ahead proves nothing once the clock is
right again (`RecoveryReadiness.passed`): it neither silences the warning about failing copies nor counts as a recent copy.
Dated copies from days still to come never push out the real ones, and a clock that fell back removes no later copy
(`BackupHistory.expired`). What was set aside once is never replaced by a later one (`SecureJson.moveAside`).

Two cloud documents cannot hold a copy that a waiting credential opens, the last good new copy, and one being written. So after
the first new copy the cloud is reported as failing and nothing there is touched, until he types or replaces that
credential. His folders and Eagle's own storage go on. Choosing a place, also the same one again, is a new choice with its
own number (`BackupLedger.choice`); a run writes to and reports about the choice it began with.
