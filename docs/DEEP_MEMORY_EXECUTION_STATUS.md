# Deep Cognitive Memory — execution status

Branch: phase8/memory-architecture (base 8fd1f2b, architecture contract).
Baseline: b1c2aeb (phase8/work, includes merged PR #11, Phase 5A).
T4 candidate: eb28e93 (phase8-codex/understanding). T4 is integrated only after its independent acceptance.

## Status
- M0: inventory and reading of the deepmemory layer DONE (this document). Reuse matrix below.
- M1: design decided (below); implementation NOT started in this checkpoint.
- M2–M5: not started.
- Nothing here is verified on a device. No benchmark has been run yet.

## Read in M0 (full text)
deepmemory/DeepMemory.kt (207), FactStore.kt (193), HybridRetriever.kt (69), TextIndex.kt (50), SecureJson.kt (92).
Not yet read in full: MemoryBackup, SessionSummaries, LocalExtractor, FactExtractor, LocalSummary, DeviceKey, MemoryCrypto, SecretFilter, Sensitivity, iaaa/MemoryStore, iaaa/SovereignMemory, iaaa/SourceLedger, cleanv2/ChatHistoryManager.

## Reuse matrix (decision per component)
| Component | Evidence in code | Decision |
|---|---|---|
| SecureJson, MemoryCrypto, DeviceKey | Fail-closed sealing with the phone key, atomic replace, .prev copy, damaged bytes set aside (AUD-001) | RETAIN |
| SecretFilter, Sensitivity | Secret and sensitive-fact gates before storage | RETAIN |
| FactStore | Versioned facts with history, provenance, statuses CONFIRMED / PROVISIONAL / CONTRADICTED / SUPERSEDED, slots for corrections, trash not delete | RETAIN, EXTEND (add valid time vs recorded time; it has one `created`/`updated` pair today) |
| FactStore.save | Rewrites the whole file on every change | Acceptable at ~1,000 facts; NOT for the archive. Archive moves to M1 store |
| TextIndex (BM25) | Light Arabic/English/French normalisation, standard k1/b | RETAIN as the lexical scorer |
| HybridRetriever | BM25 + character-trigram RRF + concept map, relevance floor | RETAIN, EXTEND (add temporal and project filters, original-source expansion) |
| DeepMemory.pastConversations | Loads ALL sessions and re-tokenises every message for every question | REPLACE with indexed archive (M1/M3). This is the scaling defect |
| DeepMemory.select / block | Profile core plus top-k facts, explicit "quoted data" marker | RETAIN, EXTEND (adaptive budget, insufficient-evidence outcome) |
| LocalExtractor, LocalSummary | Rule-based, on the phone, owner's own sentences | RETAIN |
| FactExtractor | Model-based, opt-in, provisional only | RETAIN (gated) |
| MemoryBackup | Encrypted backup and merge | RETAIN, verify restore on M5 |
| iaaa/MemoryStore, SovereignMemory | Legacy notes store (read partly via DeepMemory.migrateOldNotes) | RETIRE AFTER VERIFIED INTEGRATION (M4) |
| SourceLedger, UsageLedger | Not yet read | pending |

## Key findings (M0)
1. Scale: at 10,000 messages, pastConversations reads and tokenises the whole history on every turn. That breaks the M5 target and must be replaced by an indexed archive.
2. Storage: FactStore rewrites its full JSON file per change. Fine for facts, not for messages.
3. Retrieval quality is reusable; its data path is not.
4. Security baseline is strong and must be kept: no plaintext on disk (AUD-001).

## Library choice (decided, no new dependency needed)
- Platform SQLite (android.database.sqlite) is available with no new dependency.
- FTS5 would need plaintext content on disk, which violates the rule "never write plain text". So:
  - each archive record is sealed with the phone key (MemoryCrypto) in its own SQLite row;
  - SQLite stores only ids, timestamps, hashes and the sealed blob;
  - the BM25 index (TextIndex) is built in memory from decrypted rows at open. For 10,000 messages (~3 MB of text) this fits the 8 GB device budget.
- Rejected for now: SQLCipher (new native dependency, licence to verify); plaintext FTS5 (breaks the security rule).
- Room is not needed for this design; revisit if query complexity grows.

## Next (M1)
1. Archive record: stable id, source ref, recorded time, valid time, sha-256 of the plaintext, sealed body.
2. Transactional append and read; restart recovery; corruption test (bytes changed, row missing).
3. Synthetic round-trip test on 10,000 messages (generated, not owner data).
4. Deletion: move to trash, then purge on owner request, with audit row.

## Blockers
- Real-device checks (Realme C67) are owner-side. I cannot run them.
- Benchmarks (LoCoMo, LongMemEval) need datasets and an acceptance threshold set before tuning. Thresholds not yet defined.
- Quota: M1–M5 is several sessions of work. Each milestone will be committed and checkpointed here.

## Checkpoint: M1 compatibility gate (verified on CI, head 5bf03e6)
- Dependency: net.zetetic:sqlcipher-android 4.16.0 (+ androidx.sqlite 2.7.0). Not beta.
- 4.19.0 and 4.18.0 fail the AAR check: they require compileSdk 37. The app compiles against 35. Raising compileSdk is a build change not covered by the dependency authority, so it was NOT done. Pinned 4.16.0 instead.
- Verified on the emulator (API 34, x86_64): native library loads; FTS5 is compiled in; encrypted round-trip with MATCH works; the database file contains no plaintext of the test word; a wrong key fails closed and the file is kept.
- Runs: APK 46177383977 success; Emulator UI 46177384101 success; Quality Gate 46177384020 success.
- NOT verified: arm64 device (Realme C67) behaviour; PRAGMA temp_store and temp/WAL file leakage check (still open); backup and restore; any M2–M5 item.
- Open: compileSdk 37 decision (owner-level build change) if a newer SQLCipher is required later.

## M1 acceptance thresholds (fixed BEFORE the benchmark runs; not to be changed to fit results)
Measured on the CI emulator (API 34 x86_64). Device (Realme C67, ARM64) numbers are NOT claimed by these tests.
- Insert 10,000 synthetic records in batches of 500: total time under 120 s.
- Search over 10,000 records, 200 queries: P95 under 250 ms, P99 under 500 ms.
- Cold open of the encrypted archive (key already loaded): under 3 s.
- Restart recovery: records and count identical after close and reopen.
- Plaintext: the needle text appears in no file next to the database (db, -wal, -shm, -journal).
