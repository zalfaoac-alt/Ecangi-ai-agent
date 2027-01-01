# Memory unification plan (EAG-014 / EAG-013 / EAG-020)

Status (2026-12-05): steps 1-4 implemented and emulator-verified on Android 14/15 (owner sign-off for step 3 given 2026-12-05). See register batches C-01 and C-02 and the independent review fixes (commit 4911d0a3).

## Why
Inventory (docs/EAG014_STORE_INVENTORY.md): ~14 persisted stores; backup covers 5. Each store has its own read/write/encryption code, so new stores are easily left out of backup and cross-store writes are not atomic.

## Steps (each step has a proof before the next)
1. **Catalog guard (no data change).** One `StoreCatalog` object lists every persisted store with: name, file, class (A backed up / B candidate / C excluded / D never). Test: a scan of app/src/main for persistence primitives fails if a file is not in the catalog. Proof: JVM unit test.
2. **Backup derives from catalog (format v2 kept).** Backup payload is built from catalog class A+B entries, not a hand-written list. Test: round-trip every A/B store; fail if any A/B store is missing from the payload. Proof: JVM + one emulator backup/restore run on API 34 and 35.
3. **Single database (owner-approved, implemented).** One Android SQLite database (`eagle_vault.db`, the platform's ordinary SQLite, **not SQLCipher**). Each record is sealed before it is stored (AES-GCM with the phone's Keystore key, `MemoryCrypto`), so the database holds sealed blobs and record names, never plain memory text. The record name is not bound into the seal: a sealed blob moved to another name still opens, and the store that reads it rejects the wrong shape. Migration: read old files, write rows in a single transaction, read every row back, then keep the old files renamed and sealed.
4. **Single retrieval layer.** One query interface over all tables; the agent searches through it only. Proof: a test per memory kind that asks for an item stored in each kind and expects it to be found.
5. **Class C (task/replay state)** stays out of backup until a replay-safe design is approved (EAG-020).

## Not in scope of this plan
Signing migration (EAG-001). Device-to-device transfer design beyond the existing passphrase backup.


## Storage authority rules (Phase 1, GPT directive art. 5)

- The vault state is kept in `eagle_vault_state.json` (plain, no memory content): `migrated`, `damaged`, `acknowledgedAt`.
- Before the first migration, the old files are the authority. After it (state or renamed `.migrated-` files as evidence), they are never read or written again: if the database cannot open, memory reads and writes fail with a clear error (`UNAVAILABLE`), never an empty answer.
- A damaged database is renamed `.corrupt-…` and a fresh one opened; until the owner restores or chooses "start afresh", a missing record is reported as lost, not empty (`DAMAGED`). The same holds for a single record set aside.
- Migration is one transaction plus read-back. If the process stops before the old files are renamed, the next start compares them: the same content is retired, different content is kept as `.conflict-…` and the owner is told.
- Kept old copies (`.migrated-…`, `.conflict-…`) are sealed if they were plain text. Nothing is deleted.
- Remaining: the migration runs once at process start on the main thread (one-time cost, before any screen); the record name is not part of the seal (see step 3).

### C1 closure additions (independent audit C1-AUD-01..03)

- The database carries its own identity (row `__eagle_vault_identity`, also kept as `vaultId` in the state file), written only when the first migration completes, and renewed when the owner starts afresh or completes a restore. After that, a database without that identity (file deleted and recreated empty, zero-length, replaced half-way, another file) is `DAMAGED`, never a new empty memory, and stays reported across restarts until the owner decides.
- Old files are imported only while the first migration is unfinished (no state `migrated`, no identity). After that, an old file that reappears is never imported: it is kept sealed as `.conflict-…` and the owner is told.
- Every write (direct or read-modify-write) refuses to replace a record that cannot be opened, sealed or not; the record is set aside and the owner decides. A record still readable through its previous version was recovered and may be written.
- A restore may fill lost records while it runs, but the damaged state is cleared only after the whole restore succeeded; a failed or partial restore leaves it reported, also after a restart.

- A database that is not this phone's recorded memory (another identity, or replaced after damage) never becomes it with its contents: before the owner starts afresh or restores, its records are set aside (kept, never deleted) and it receives a new identity; the damaged state stays until that decision completes.

### Restoration requirements recorded for C2 (not started)

- Full restore coverage, checkpoint consistency, partial backup handling and restore concurrency (independent audit, mandatory for C2).

- Restore across stores is staged, not one transaction: define what the owner sees for a restore that stopped between stages (which records are restored, which still lost).
- Verify restored records against the backup content (counts or hashes) before the damaged state is cleared.
- Ledgers and settings (EAG-014 extras) failing after memory was restored currently keep the damaged state: decide whether that is the intended owner experience or a separate notice.
- Conflict files (`.conflict-…`) need an owner path to review, import or discard them.
- A device test on the real database for: file deleted, zero-length file, restore interrupted by a process kill.
