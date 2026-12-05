# Memory unification plan (EAG-014 / EAG-013 / EAG-020)

Status (2026-12-05): steps 1-4 implemented and emulator-verified on Android 14/15 (owner sign-off for step 3 given 2026-12-05). See register batches C-01 and C-02 and the independent review fixes (commit 4911d0a3).

## Why
Inventory (docs/EAG014_STORE_INVENTORY.md): ~14 persisted stores; backup covers 5. Each store has its own read/write/encryption code, so new stores are easily left out of backup and cross-store writes are not atomic.

## Steps (each step has a proof before the next)
1. **Catalog guard (no data change).** One `StoreCatalog` object lists every persisted store with: name, file, class (A backed up / B candidate / C excluded / D never). Test: a scan of app/src/main for persistence primitives fails if a file is not in the catalog. Proof: JVM unit test.
2. **Backup derives from catalog (format v2 kept).** Backup payload is built from catalog class A+B entries, not a hand-written list. Test: round-trip every A/B store; fail if any A/B store is missing from the payload. Proof: JVM + one emulator backup/restore run on API 34 and 35.
3. **Single encrypted database (needs owner sign-off).** One SQLCipher database, one table per store type, one key. Migration: read old files, write rows in a single transaction, keep old files until verified, then remove. Failure of any step leaves old files intact. Proof: migration test with injected failure at each step; restore test on a fresh profile.
4. **Single retrieval layer.** One query interface over all tables; the agent searches through it only. Proof: a test per memory kind that asks for an item stored in each kind and expects it to be found.
5. **Class C (task/replay state)** stays out of backup until a replay-safe design is approved (EAG-020).

## Not in scope of this plan
Signing migration (EAG-001). Device-to-device transfer design beyond the existing passphrase backup.
