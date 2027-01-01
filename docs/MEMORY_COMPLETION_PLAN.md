# Memory completion plan (phase 4) — conformance with the mainstream agent-memory design

Owner's rule (Dec 16 2026): no invention; match what mainstream AI agents use (Letta/MemGPT, mem0, ChatGPT memory, Signal/Element for encrypted local search).

## Mainstream design vs Eagle today
| Standard element | Mainstream practice | Eagle today | Status |
|---|---|---|---|
| Core memory (always in context) | Letta core blocks: small profile facts sent every turn | PROFILE facts in FactStore, sent every message | Conforms |
| Fact lifecycle | mem0: ADD / UPDATE / DELETE / NOOP, history kept | add/update/upsertSlot/trash, history, CONTRADICTED/SUPERSEDED | Conforms |
| Owner control | view, edit, delete, restore | memory screen, trash, restore | Conforms |
| Secrets never stored | filter | SecretFilter | Conforms |
| Encryption at rest | SQLCipher / Keystore | per-record AES-GCM, Keystore key | Conforms (different mechanism) |
| Backup / move to new phone | encrypted export | passphrase backup + restore + verification | Conforms |
| Hybrid retrieval | keyword (BM25/FTS) + similarity, fused by RRF | BM25 + trigram + concept map, RRF k=60 | Conforms |
| Archival memory at scale | indexed store (SQLite FTS / vector index), query touches only candidates | full scan of every row per question; whole store in one file | **Does not conform** |

## Measured gap (JVM, this repo's HybridRetriever, one query)
10,000 facts 0.9 s; 50,000 facts 2.1 s; 200,000 facts 7.6 s (grows linearly; 1,000,000 would be ~40 s and exceed phone memory).
Writes rewrite the whole encrypted file; a chat's messages are one stored blob.

## Stages (each needs proof before the next)
1. **Archive index** (SQLCipher + FTS5, passphrase wrapped by the Keystore key, rebuildable from the vault): conversation rows and notes indexed incrementally by stable reference; search = FTS5 candidates (top few hundred) then the existing rerank + thresholds. Gate: JVM test of ranking equivalence on small sets; emulator test on a 100,000-row database with query time target < 150 ms.
2. **Row storage for facts** (one row per fact, indexed by slot/status/updated) replacing the single encrypted file; FactStore API unchanged; backup/restore/verification re-pointed. Gate: all existing FactStore/Backup/Restore tests green unchanged.
3. **Scale proof**: 1,000,000-fact synthetic load on the emulator: insert, query, backup, restore, process kill during write.

Nothing in the red lines changes: no secret stored, trash before delete, no financial data, owner approval rules unchanged.
